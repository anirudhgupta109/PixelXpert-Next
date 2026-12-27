package sh.anirudhgupta109.pxn.xposed.modpacks.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserHandle
import android.util.SparseArray
import io.github.libxposed.api.XposedModuleInterface
import sh.anirudhgupta109.pxn.xposed.XPrefs.Xprefs
import sh.anirudhgupta109.pxn.xposed.XposedModPack
import sh.anirudhgupta109.pxn.xposed.annotations.FrameworkModPack
import sh.anirudhgupta109.pxn.xposed.utils.reflection.ReflectedClass
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.callMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.getObjectField

/**
 * Restarts the always-on VPN after its app is killed.
 *
 * The framework starts an always-on VPN on unlock and after an app update, but
 * a crash or low-memory kill only tears the tunnel down. While a VPN is up the
 * framework stays bound to its service, so this pack watches that binder: it
 * dies with the process, but not when the user disconnects from inside the app.
 */
@FrameworkModPack
class AlwaysOnVpnRestart(context: Context) : XposedModPack(context) {

	private inner class Watch(val vpn: Any, val binder: IBinder, val packageName: String) : IBinder.DeathRecipient {
		var disconnectedAt = 0L

		override fun binderDied() = onVpnDied(this)

		fun unlink() {
			runCatching { binder.unlinkToDeath(this, 0) }
		}
	}

	private class Backoff {
		var restartAt = 0L
		var delay = 0L
		var pending: Thread? = null
	}

	@Volatile
	private var enabled = false

	/** Both keyed by the framework's per-user `Vpn`, and guarded by [watches]. */
	private val watches = HashMap<Any, Watch>()
	private val backoffs = HashMap<Any, Backoff>()

	override fun onPreferenceUpdated(vararg key: String?) {
		enabled = Xprefs.getBoolean("restart_always_on_vpn", false)
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		// establish() runs with mVpns locked, so the connection is stored by
		// the time watchVpns() gets that lock.
		ReflectedClass.of("com.android.server.connectivity.Vpn\$Connection")
			.after("onServiceConnected")
			.run { watchVpns() }

		ReflectedClass.of("com.android.server.connectivity.Vpn")
			.after("cleanupVpnStateLocked")
			.run { param ->
				synchronized(watches) {
					watches[param.thisObject]?.disconnectedAt = SystemClock.elapsedRealtime()
				}
			}

		// After a hot reload the VPN is already up.
		watchVpns()
	}

	override fun onUnloaded() {
		synchronized(watches) {
			watches.values.forEach { it.unlink() }
			watches.clear()
		}
	}

	/** Does nothing until the VPN service is published during boot. */
	private fun watchVpns() {
		val service = ReflectedClass.of("android.os.ServiceManager")
			.callStaticMethod("getService", "vpn_management") ?: return
		val vpns = getObjectField(service, "mVpns") as SparseArray<*>
		synchronized(vpns) {
			for (i in 0 until vpns.size()) watch(vpns.valueAt(i)!!)
		}
	}

	private fun watch(vpn: Any) {
		val connection = getObjectField(vpn, "mConnection") ?: return
		val binder = getObjectField(connection, "mService") as? IBinder ?: return

		synchronized(watches) {
			// The user may have reconnected while a restart was still waiting.
			backoffs[vpn]?.pending?.interrupt()

			watches[vpn]?.unlink()
			val watch = Watch(vpn, binder, getObjectField(vpn, "mPackage") as String)
			watches[vpn] = watch
			try {
				binder.linkToDeath(watch, 0)
			} catch (_: RemoteException) {
				watch.binderDied()
			}
		}
	}

	private fun onVpnDied(watch: Watch) {
		synchronized(watches) {
			if (!watches.remove(watch.vpn, watch) || !enabled) return

			// A kill closes the tunnel moments before the binder dies. A longer
			// gap means the VPN had already been disconnected on purpose.
			val now = SystemClock.elapsedRealtime()
			if (watch.disconnectedAt != 0L && now - watch.disconnectedAt > KILL_WINDOW) return

			val backoff = backoffs.getOrPut(watch.vpn) { Backoff() }
			val delay = if (backoff.delay != 0L && now - backoff.restartAt < CRASH_LOOP_WINDOW) {
				(backoff.delay * 2).coerceAtMost(MAX_RESTART_DELAY)
			} else {
				MIN_RESTART_DELAY
			}
			backoff.delay = delay
			backoff.restartAt = now + delay
			backoff.pending = startTrackedThread("pxn-vpn-restart") {
				Thread.sleep(delay)
				runCatching { restart(watch.vpn, watch.packageName) }
					.onFailure { log("AlwaysOnVpnRestart: restart failed", it) }
			}
		}
	}

	private fun restart(vpn: Any, packageName: String) {
		if (!enabled || callMethod(vpn, "getAlwaysOnPackage") != packageName) return

		// False while the app is being replaced, when startAlwaysOnVpn() would
		// clear the always-on setting. The framework restarts it after that.
		if (callMethod(vpn, "isAlwaysOnPackageSupported", packageName) != true) return

		val user = UserHandle.getUserHandleForUid(getObjectField(vpn, "mOwnerUID") as Int)
		val userContext = callMethod(mContext, "createContextAsUser", user, 0) as Context
		val app = userContext.packageManager.getApplicationInfo(packageName, 0)
		if (app.flags and ApplicationInfo.FLAG_STOPPED != 0) return

		// An app that exits right after the user disconnects closes the tunnel just
		// like a kill does, but only a kill or crash is recorded as one.
		val exit = userContext.getSystemService(ActivityManager::class.java)
			.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()
		if (exit?.reason == ApplicationExitInfo.REASON_EXIT_SELF && exit.status == 0) return

		log("AlwaysOnVpnRestart: restarting $packageName for $user")
		callMethod(vpn, "startAlwaysOnVpn")
	}

	private companion object {
		const val KILL_WINDOW = 2_000L
		const val CRASH_LOOP_WINDOW = 60_000L
		const val MIN_RESTART_DELAY = 1_000L
		const val MAX_RESTART_DELAY = 300_000L
	}
}
