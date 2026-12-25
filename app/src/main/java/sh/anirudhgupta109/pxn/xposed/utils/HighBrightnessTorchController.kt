package sh.anirudhgupta109.pxn.xposed.utils

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import sh.anirudhgupta109.pxn.Constants
import sh.anirudhgupta109.pxn.xposed.XPrefs
import sh.anirudhgupta109.pxn.xposed.utils.reflection.HookHelper.callMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.HookHelper.getObjectField
import sh.anirudhgupta109.pxn.xposed.utils.reflection.ReflectedClass
import sh.anirudhgupta109.pxn.xposed.utils.toolkit.Logger
import java.util.Collections
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Holds the torch open through camera2 while pushing the Google
 * `experimental2020` flashlight brightness keys, which is what lets the panel
 * run brighter than the usual ceiling while the light is on.
 *
 * Only SystemUI opens the camera, since its own flashlight controls would see a
 * camera held by another process as busy. Elsewhere, levels are sent to SystemUI,
 * which reports every change back to system_server.
 *
 * It is a lazily built singleton: [init] creates the one instance and
 * [getInstance] hands it out (null until [init] has run).
 */
class HighBrightnessTorchController private constructor(private val context: Context) {
	private val ownsCamera = Application.getProcessName() == Constants.SYSTEM_UI_PACKAGE
	private val cameraManager: CameraManager?
	private val mainHandler = Handler(Looper.getMainLooper())
	private val cameraThread = HandlerThread("HighBrightnessTorch")
	private val cameraHandler: Handler
	private val cameraExecutor: Executor
	private val surfaceTexture = SurfaceTexture(0)
	private val surface = Surface(surfaceTexture)

	private var cameraId: String? = null
	private var maxBrightness = -1
	private var stockMaxBrightness = 1

	@Volatile
	private var curBrightness = 0
		set(value) {
			if (field == value) return
			field = value
			// Fades change the level every frame, so updates are batched.
			if (ownsCamera && !cameraHandler.hasCallbacks(reportLevel)) {
				cameraHandler.postDelayed(reportLevel, 50)
			}
		}
	private val reportLevel = Runnable { sendLevel(Constants.SYSTEM_FRAMEWORK_PACKAGE) }
	private val levelReceiver = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) {
			val level = intent.getIntExtra(EXTRA_LEVEL, 0)
			if (ownsCamera) {
				SystemUtils.setFlash(level > 0, level, false)
			} else {
				curBrightness = level
			}
		}
	}
	private var isActivating = false
	private var camera: CameraDevice? = null
	private var session: CameraCaptureSession? = null

	companion object {
		private var instance: HighBrightnessTorchController? = null

		private const val EXTRA_LEVEL = "level"

		// Held by both processes and never granted to other apps.
		private const val LEVEL_PERMISSION = "android.permission.STATUS_BAR_SERVICE"

		private const val NS_2020 = "com.google.pixel.experimental2020"
		private val REQUEST_FLASHLIGHT_BRIGHTNESS =
			CaptureRequest.Key(NS_2020 + ".flashlightBrightness", Integer.TYPE)
		private val REQUEST_FLASHLIGHT_BRIGHTNESS_ENABLED =
			CaptureRequest.Key(NS_2020 + ".flashlightBrightnessEnabled", java.lang.Boolean.TYPE)
		private val CHARACTERISTICS_FLASHLIGHT_BRIGHTNESS_LEVEL_MAX =
			CameraCharacteristics.Key(NS_2020 + ".flashlightBrightnessLevelMax", Integer.TYPE)

		/** Builds the shared instance on the first call; later calls do nothing. */
		@JvmStatic
		fun init(context: Context) {
			if (instance == null) {
				instance = HighBrightnessTorchController(context)
			}
		}

		/** The shared instance, or null when [init] has not run yet. */
		@JvmStatic
		fun getInstance(): HighBrightnessTorchController? = instance

		/** Shuts the controller down and drops the singleton before a hot reload. */
		@JvmStatic
		fun release() {
			instance?.releaseInstance()
			instance = null
		}
	}

	init {
		cameraThread.start()
		cameraHandler = Handler(cameraThread.looper)
		cameraExecutor = Executor { command -> cameraHandler.post(command) }
		cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
		updateCameraDetails()
		runCatching {
			context.registerReceiver(
				levelReceiver,
				IntentFilter(Constants.ACTION_TORCH_LEVEL),
				LEVEL_PERMISSION,
				cameraHandler,
				Context.RECEIVER_EXPORTED,
			)
		}.onFailure { Logger.log(it) }
		// A restarted SystemUI has lost the camera, so clear the level system_server knows.
		if (ownsCamera) cameraHandler.post(reportLevel)
	}

	private fun sendLevel(targetPackage: String) {
		runCatching {
			context.sendBroadcast(
				Intent(Constants.ACTION_TORCH_LEVEL)
					.setPackage(targetPackage)
					.addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_RECEIVER_REGISTERED_ONLY)
					.putExtra(EXTRA_LEVEL, curBrightness),
				LEVEL_PERMISSION,
			)
		}.onFailure { Logger.log(it) }
	}

	private fun updateCameraDetails(): Boolean {
		if (cameraManager == null) return false
		try {
			for (id in cameraManager.cameraIdList) {
				val characteristics = cameraManager.getCameraCharacteristics(id)
				val flashAvailable = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
				if (flashAvailable != null && flashAvailable) {
					val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
					if (lensFacing != null && lensFacing == CameraMetadata.LENS_FACING_BACK) {
						try {
							val max = characteristics.get(CHARACTERISTICS_FLASHLIGHT_BRIGHTNESS_LEVEL_MAX)
							if (max != null && max > 0) {
								cameraId = id
								maxBrightness = max
								stockMaxBrightness = characteristics.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
								return true
							}
						} catch (e: IllegalArgumentException) {
							// Key not supported
						}
					}
				}
			}
		} catch (e: Exception) {
		}
		return false
	}

	/** Whether the `experimental2020` flashlight brightness keys exist on this device. */
	fun isSupported(): Boolean {
		if (maxBrightness == -1) {
			updateCameraDetails()
		}
		return maxBrightness > 0
	}

	/** Highest level the device accepts, re-probing the camera if it was never read. */
	fun getMaxBrightness(): Int {
		if (maxBrightness == -1) {
			updateCameraDetails()
		}
		return maxBrightness
	}

	/** The level currently applied to the torch, or 0 when it is off. */
	fun getCurrentBrightness(): Int = curBrightness

	/** The current level on the scale of the stock flashlight, whose maximum is lower. */
	fun getStockBrightness(): Int =
		max(1, (curBrightness.toFloat() * stockMaxBrightness / maxBrightness).roundToInt())

	/** Converts a level of the stock flashlight to this torch's scale. */
	fun fromStockBrightness(level: Int): Int =
		max(1, (level.toFloat() * maxBrightness / stockMaxBrightness).roundToInt())

	/** True while the torch is lit or being opened. */
	fun isOn(): Boolean = curBrightness > 0

	/** Whether [id] is the camera this controller is lighting the torch through. */
	fun isHolding(id: String?): Boolean = isOn() && id == cameraId

	/**
	 * Applies [brightness] clamped to `0..maxBrightness`. Zero closes the
	 * camera; anything else is persisted and either opens the camera, re-captures,
	 * or just records the level while a previous activation is still running.
	 */
	@Synchronized
	fun setBrightness(brightness: Int) {
		if (!isSupported()) return

		val level = min(max(brightness, 0), maxBrightness)

		if (level == 0) {
			closeCamera()
			return
		}

		XPrefs.Xprefs.edit().putInt(Constants.TORCH_LEVEL_KEY, level).apply()

		if (level == curBrightness) return
		curBrightness = level

		if (!ownsCamera) {
			cameraHandler.post { sendLevel(Constants.SYSTEM_UI_PACKAGE) }
			return
		}

		if (camera == null && !isActivating) {
			openCamera()
		} else {
			performCapture()
		}
		if (isOn()) notifyTorchCallbacks()
	}

	/** Turns the torch off if it is on, otherwise restores the last saved level. */
	fun toggle() {
		if (isOn()) {
			setBrightness(0)
		} else {
			val lastBrightness = XPrefs.Xprefs.getInt(Constants.TORCH_LEVEL_KEY, maxBrightness)
			setBrightness(lastBrightness)
		}
	}

	private fun openCamera() {
		isActivating = true
		try {
			cameraManager!!.openCamera(
				cameraId!!,
				object : CameraDevice.StateCallback() {
					override fun onOpened(c: CameraDevice) = synchronized(this@HighBrightnessTorchController) {
						if (isOn()) {
							camera = c
							createSession(c)
						} else {
							// Turned off while the camera was still opening.
							isActivating = false
							c.close()
						}
					}

					override fun onDisconnected(c: CameraDevice) = onCameraLost(c)

					override fun onError(c: CameraDevice, error: Int) = onCameraLost(c)
				},
				cameraHandler,
			)
		} catch (e: CameraAccessException) {
			onCameraLost(null)
		} catch (e: SecurityException) {
			onCameraLost(null)
		}
	}

	private fun createSession(device: CameraDevice) {
		try {
			val sessionConfig = SessionConfiguration(
				SessionConfiguration.SESSION_REGULAR,
				Collections.singletonList(OutputConfiguration(surface)),
				cameraExecutor,
				object : CameraCaptureSession.StateCallback() {
					override fun onConfigured(s: CameraCaptureSession) = synchronized(this@HighBrightnessTorchController) {
						if (camera === device) {
							session = s
							isActivating = false
							performCapture()
						}
					}

					override fun onConfigureFailed(s: CameraCaptureSession) = onCameraLost(device)
				},
			)
			device.createCaptureSession(sessionConfig)
		} catch (e: CameraAccessException) {
			onCameraLost(device)
		}
	}

	/** Drops the torch after a failure or after another client took the camera. */
	@Synchronized
	private fun onCameraLost(device: CameraDevice?) {
		if (camera != null && camera !== device) return
		device?.close()
		isActivating = false
		closeCamera()
		notifyTorchCallbacks()
	}

	/**
	 * Replays the torch status to this process's callbacks. The camera service
	 * only reports the camera as busy, so it never announces our level changes.
	 */
	private fun notifyTorchCallbacks() {
		runCatching {
			val global = ReflectedClass.of("android.hardware.camera2.CameraManager\$CameraManagerGlobal")
				.callStaticMethod("get")
			synchronized(getObjectField<Any>(global, "mLock")) {
				getObjectField<Map<Any, Any>>(global, "mTorchCallbackMap").forEach { (callback, executor) ->
					callMethod<Any?>(global, "updateTorchCallbackLocked", callback, executor)
				}
			}
		}.onFailure { Logger.log(it) }
	}

	private fun performCapture() {
		if (session == null || curBrightness == 0) return
		try {
			val builder = session!!.device.createCaptureRequest(CameraDevice.TEMPLATE_MANUAL)
			builder.addTarget(surface)
			builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)
			builder.set(REQUEST_FLASHLIGHT_BRIGHTNESS_ENABLED, true)
			builder.set(REQUEST_FLASHLIGHT_BRIGHTNESS, curBrightness)
			session!!.capture(builder.build(), null, cameraHandler)
		} catch (e: CameraAccessException) {
			closeCamera()
		}
	}

	/** Zeroes the level and releases the session and device, ignoring close failures. */
	@Synchronized
	fun closeCamera() {
		curBrightness = 0
		if (!ownsCamera) {
			cameraHandler.post { sendLevel(Constants.SYSTEM_UI_PACKAGE) }
			return
		}
		// A pending open cannot be cancelled, so onOpened releases that device.
		if (camera == null) return
		isActivating = false
		runCatching { session?.close() }
		session = null
		runCatching { camera?.close() }
		camera = null
	}

	/** Closes the camera and stops the private handler thread. */
	private fun releaseInstance() {
		runCatching { context.unregisterReceiver(levelReceiver) }
		closeCamera()
		cameraThread.quitSafely()
		runCatching { surface.release() }
		runCatching { surfaceTexture.release() }
	}
}
