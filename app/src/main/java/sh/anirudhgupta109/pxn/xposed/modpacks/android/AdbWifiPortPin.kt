package sh.anirudhgupta109.pxn.xposed.modpacks.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import io.github.libxposed.api.XposedModuleInterface
import sh.anirudhgupta109.pxn.R
import sh.anirudhgupta109.pxn.xposed.XPLauncher
import sh.anirudhgupta109.pxn.xposed.XPrefs.Xprefs
import sh.anirudhgupta109.pxn.xposed.XposedModPack
import sh.anirudhgupta109.pxn.xposed.annotations.FrameworkModPack
import sh.anirudhgupta109.pxn.xposed.utils.reflection.ReflectedClass
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.callMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.setObjectField
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * Pins the wireless-debugging adb port to a fixed number so `adb connect`
 * targets survive adbd picking a fresh ephemeral port each time.
 *
 * `AdbDebuggingManager$AdbDebuggingHandler` is told when the adbd wifi server
 * comes up and goes down; the connected hook records the port adbd actually
 * chose, and - when `pin_wireless_adb` is on - starts a TCP forwarder that
 * listens on `pinned_adb_port` (default 5555) and relays both directions of
 * every accepted connection to that real port. The disconnected hook tears the
 * listener down again. A preference change replaces the listener only when the
 * port changed or pinning was switched, so flipping settings while idle just
 * updates the cached values.
 *
 * The framework stops the adbd wifi server whenever Wi-Fi drops, which also
 * cuts off adb over a VPN on mobile data. `pinned_adb_without_wifi` keeps it
 * running then, but a Wi-Fi network the user has not allowed still stops it.
 *
 * The forwarder is plain blocking sockets: one accept loop thread, one thread
 * per direction per client, and both directions closing both sockets when
 * either side ends - no async, no selectors.
 */
@FrameworkModPack
class AdbWifiPortPin(context: Context) : XposedModPack(context) {

	@Volatile
	private var pinWirelessAdb = false
	private var pinnedAdbPort = 5555

	@Volatile
	private var vpnOnly = false

	@Volatile
	private var withoutWifi = false

	/** The framework's `AdbDebuggingHandler`, known once wireless debugging was on. */
	@Volatile
	private var adbHandler: Handler? = null

	private var serverSocket: ServerSocket? = null

	@Volatile
	private var currentTargetPort = -1
	private val clientSockets = Collections.synchronizedSet(HashSet<Socket>())

	override fun onPreferenceUpdated(vararg key: String?) {
		if (key.isNotEmpty() && key.none { it?.contains("adb") == true }) return

		val keptWithoutWifi = keepWithoutWifi()
		pinWirelessAdb = Xprefs.getBoolean("pin_wireless_adb", false)
		pinnedAdbPort = Xprefs.getString("pinned_adb_port", "5555")?.toIntOrNull() ?: 5555
		vpnOnly = Xprefs.getBoolean("pinned_adb_vpn_only", false)
		withoutWifi = Xprefs.getBoolean("pinned_adb_without_wifi", false)

		updateTcpForwarder()
		if (vpnOnly) {
			synchronized(clientSockets) { clientSockets.toList() }
				.filterNot { arrivedThroughVpn(it) }
				.forEach { closeSockets(it, null) }
		}

		// Without Wi-Fi the framework has nothing left to react to, so a change
		// here has to start or stop the server itself.
		if (keepWithoutWifi() != keptWithoutWifi && !isWifiConnected()) {
			adbHandler?.sendEmptyMessage(if (keptWithoutWifi) MSG_STOP_TLS_SERVICE else MSG_START_TLS_SERVICE)
		}
	}

	override fun onSaveHotReloadState(outState: MutableMap<String, Any?>) {
		outState["targetPort"] = currentTargetPort
		outState["adbHandler"] = adbHandler
	}

	override fun onRestoreHotReloadState(savedState: Map<String, Any?>) {
		adbHandler = savedState["adbHandler"] as? Handler
		currentTargetPort = savedState["targetPort"] as? Int ?: -1
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		val AdbDebuggingHandlerClass = ReflectedClass.of("com.android.server.adb.AdbDebuggingManager\$AdbDebuggingHandler")

		AdbDebuggingHandlerClass
			.before("onAdbdWifiServerConnected")
			.run { param ->
				currentTargetPort = param.args[0] as Int
				updateTcpForwarder()
			}

		AdbDebuggingHandlerClass
			.before("onAdbdWifiServerDisconnected")
			.run { param ->
				currentTargetPort = -1
				updateTcpForwarder()
			}

		AdbDebuggingHandlerClass
			.after("startAdbWifiIfTrusted")
			.run { param ->
				val handler = param.thisObject as Handler
				adbHandler = handler
				if (!keepWithoutWifi() || param.getResult<Any?>() == true) return@run

				if (isWifiConnected()) {
					// The framework expects the server to be stopped already
					// when it finds a network that has not been allowed.
					handler.sendEmptyMessage(MSG_STOP_TLS_SERVICE)
				} else if (currentTargetPort == -1) {
					callMethod(handler, "ensureAdbDebuggingThreadAlive")
					callMethod(handler, "startAdbdWifi")
				}
			}

		ReflectedClass.ofIfPossible("com.android.server.adb.AdbWifiNetworkMonitor")
			.before("onLost")
			.run { param ->
				if (keepWithoutWifi()) {
					setObjectField(param.thisObject, "mLastSSID", null)
					// Brings the server back if the lost network had stopped it.
					adbHandler?.sendEmptyMessage(MSG_START_TLS_SERVICE)
					param.setResult(null)
				}
			}
	}

	override fun onUnloaded() {
		stopTcpForwarder()
	}

	private fun keepWithoutWifi() = pinWirelessAdb && withoutWifi

	/** Matches how the framework decides that there is no Wi-Fi network to check. */
	private fun isWifiConnected() =
		(mContext.getSystemService(WifiManager::class.java)?.connectionInfo?.networkId ?: -1) != -1

	@Synchronized
	private fun updateTcpForwarder() {
		if (!pinWirelessAdb || currentTargetPort == -1) {
			stopTcpForwarder()
			return
		}

		// The accept loop reads the target port for each client, so a listener
		// that is already on the right port can stay.
		if (serverSocket?.isClosed == false && serverSocket?.localPort == pinnedAdbPort) return

		stopTcpForwarder()
		val server = try {
			ServerSocket(pinnedAdbPort)
		} catch (e: Exception) {
			log("AdbWifiPortPin: cannot listen on port $pinnedAdbPort", e)
			notifyPortUnavailable(pinnedAdbPort)
			return
		}
		serverSocket = server

		startTrackedThread("pxn-adb-forwarder") {
			// accept() throws once stopTcpForwarder() closes the listener.
			runCatching {
				server.use {
					while (true) {
						val clientSocket = server.accept()
						clientSockets += clientSocket
						if (vpnOnly && !arrivedThroughVpn(clientSocket)) {
							closeSockets(clientSocket, null)
							continue
						}
						startTrackedThread("pxn-adb-client") { forward(clientSocket, currentTargetPort) }
					}
				}
			}
		}
	}

	/** The framework drops packets for a VPN address that arrive on another interface. */
	private fun arrivedThroughVpn(socket: Socket): Boolean = runCatching {
		val connectivityManager = mContext.getSystemService(ConnectivityManager::class.java)
		connectivityManager.allNetworks.any { network ->
			connectivityManager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
				connectivityManager.getLinkProperties(network)?.linkAddresses?.any { it.address == socket.localAddress } == true
		}
	}.getOrDefault(false)

	private fun notifyPortUnavailable(port: Int) {
		runCatching {
			val resources = XPLauncher.moduleResources ?: return
			val manager = notificationManager ?: return
			val title = resources.getString(R.string.pinned_adb_port_unavailable_title)
			manager.createNotificationChannel(
				NotificationChannel(NOTIFICATION_TAG, title, NotificationManager.IMPORTANCE_DEFAULT),
			)
			manager.notify(
				NOTIFICATION_TAG,
				NOTIFICATION_ID,
				Notification.Builder(mContext, NOTIFICATION_TAG)
					.setSmallIcon(android.R.drawable.stat_notify_error)
					.setContentTitle(title)
					.setContentText(resources.getString(R.string.pinned_adb_port_unavailable_text, port))
					.build(),
			)
		}
	}

	private val notificationManager: NotificationManager?
		get() = mContext.getSystemService(NotificationManager::class.java)

	@Synchronized
	private fun stopTcpForwarder() {
		runCatching { serverSocket?.close() }
		serverSocket = null
		runCatching { notificationManager?.cancel(NOTIFICATION_TAG, NOTIFICATION_ID) }

		val activeClients = synchronized(clientSockets) { clientSockets.toList() }
		clientSockets.clear()
		activeClients.forEach { closeSockets(it, null) }
	}

	private fun forward(clientSocket: Socket, targetPort: Int) {
		try {
			val targetSocket = Socket("localhost", targetPort)

			startTrackedThread("pxn-adb-pipe") {
				try {
					val input: InputStream = clientSocket.getInputStream()
					val out: OutputStream = targetSocket.getOutputStream()
					val buffer = ByteArray(4096)
					var read = input.read(buffer)
					while (read != -1) {
						out.write(buffer, 0, read)
						out.flush()
						read = input.read(buffer)
					}
				} catch (e: Exception) {
				} finally {
					closeSockets(clientSocket, targetSocket)
				}
			}

			startTrackedThread("pxn-adb-pipe") {
				try {
					val input: InputStream = targetSocket.getInputStream()
					val out: OutputStream = clientSocket.getOutputStream()
					val buffer = ByteArray(4096)
					var read = input.read(buffer)
					while (read != -1) {
						out.write(buffer, 0, read)
						out.flush()
						read = input.read(buffer)
					}
				} catch (e: Exception) {
				} finally {
					closeSockets(clientSocket, targetSocket)
				}
			}
		} catch (e: Exception) {
			closeSockets(clientSocket, null)
		}
	}

	private fun closeSockets(s1: Socket?, s2: Socket?) {
		if (s1 != null) clientSockets.remove(s1)
		try {
			if (s1 != null) s1.close()
		} catch (e: Exception) {
		}
		try {
			if (s2 != null) s2.close()
		} catch (e: Exception) {
		}
	}

	private companion object {
		const val NOTIFICATION_TAG = "pxn_pinned_adb_port"
		const val NOTIFICATION_ID = 1

		// Messages of AdbDebuggingHandler
		const val MSG_START_TLS_SERVICE = 32
		const val MSG_STOP_TLS_SERVICE = 33
	}
}
