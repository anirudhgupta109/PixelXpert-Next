package sh.anirudhgupta109.pxn.xposed.modpacks.android

import android.app.NotificationManager
import android.content.Context
import android.os.UserHandle
import io.github.libxposed.api.XposedModuleInterface
import sh.anirudhgupta109.pxn.xposed.XPrefs.Xprefs
import sh.anirudhgupta109.pxn.xposed.XposedModPack
import sh.anirudhgupta109.pxn.xposed.annotations.FrameworkModPack
import sh.anirudhgupta109.pxn.xposed.utils.reflection.ReflectedClass
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.callMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.getStaticObjectField

/**
 * Hides the "USB debugging connected" and "Wireless debugging connected"
 * notifications, whose channel can't be turned off in Settings.
 *
 * Only posting is skipped, so the framework still tracks both as shown and they
 * return with the next connection after this is turned off.
 */
@FrameworkModPack
class HideDebuggingNotifications(context: Context) : XposedModPack(context) {

	@Volatile
	private var hide = false

	override fun onPreferenceUpdated(vararg key: String?) {
		if (key.isNotEmpty() && "hide_debugging_notifications" !in key) return

		hide = Xprefs.getBoolean("hide_debugging_notifications", false)
		if (!hide) return

		// Fails early in boot, when there is no notification service yet.
		runCatching {
			val manager = mContext.getSystemService(NotificationManager::class.java)
			val allUsers = getStaticObjectField(UserHandle::class.java, "ALL")
			NOTIFICATION_IDS.forEach { callMethod(manager, "cancelAsUser", null, it, allUsers) }
		}
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		ReflectedClass.of(NotificationManager::class.java)
			.before("notifyAsUser")
			.run { param ->
				if (hide && param.args[0] == null && param.args[1] in NOTIFICATION_IDS) param.setResult(null)
			}
	}

	private companion object {
		/** `NOTE_ADB_ACTIVE` and `NOTE_ADB_WIFI_ACTIVE` in the framework's `SystemMessage`. */
		val NOTIFICATION_IDS = listOf(26, 62)
	}
}
