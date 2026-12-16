package sh.anirudhgupta109.pxn.xposed.modpacks.systemui

import android.content.Context
import io.github.libxposed.api.XposedModuleInterface
import sh.anirudhgupta109.pxn.xposed.XPrefs.Xprefs
import sh.anirudhgupta109.pxn.xposed.XposedModPack
import sh.anirudhgupta109.pxn.xposed.annotations.SystemUIModPack
import sh.anirudhgupta109.pxn.xposed.utils.reflection.ReflectedClass
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.callMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.getBooleanField
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.getObjectField

/**
 * Auto-submits PIN unlock when `easyUnlockEnabled` is active by hooking
 * `LockPatternUtils.isAutoPinConfirmEnabled`.
 *
 * `WakeUpToSecurityInput` additionally pulls up the primary bouncer whenever
 * the device wakes while the lock screen is dismissible.
 */
@SystemUIModPack
class EasyUnlock(context: Context) : XposedModPack(context) {

	companion object {
		private var WakeUpToSecurityInput = false
	}

	private var easyUnlockEnabled = false

	override fun onPreferenceUpdated(vararg key: String?) {
		easyUnlockEnabled = Xprefs.getBoolean("easyUnlockEnabled", false)
		WakeUpToSecurityInput = Xprefs.getBoolean("WakeUpToSecurityInput", false)
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		val StatusBarKeyguardViewManagerClass = ReflectedClass.of(
			"com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager",
		)
		val LockPatternUtilsClass = ReflectedClass.ofIfPossible("com.android.internal.widget.LockPatternUtils")

		StatusBarKeyguardViewManagerClass
			.before("onDozingChanged")
			.run { param ->
				//noinspection ConstantValue
				// waking up
				if (WakeUpToSecurityInput && param.args[0]!!.equals(false) &&
					(!getBooleanField(getObjectField(param.thisObject, "mKeyguardStateController"), "mCanDismissLockScreen"))
				) {
					runCatching {
						callMethod(param.thisObject, "showPrimaryBouncer", "PXAsked")
					}.onFailure {
						callMethod(param.thisObject, "showPrimaryBouncer", "PXAsked", true)
					}
				}
			}

		LockPatternUtilsClass
			.takeIf { it.clazz != null }
			?.after("isAutoPinConfirmEnabled")
			?.run { param ->
				if (!easyUnlockEnabled) return@run
				try {
					val userId = param.args[0] as Int
					val pinLength = callMethod(param.thisObject, "getPinLength", userId) as Int
					param.setResult(pinLength > 0)
				} catch (e: Throwable) {
					param.setResult(false)
				}
			}
	}
}
