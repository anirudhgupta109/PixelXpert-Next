package sh.anirudhgupta109.pxn.xposed.modpacks.systemui

import android.content.Context
import io.github.libxposed.api.XposedModuleInterface
import sh.anirudhgupta109.pxn.annotations.ModPackPriority
import sh.anirudhgupta109.pxn.xposed.XPrefs.Xprefs
import sh.anirudhgupta109.pxn.xposed.XposedModPack
import sh.anirudhgupta109.pxn.xposed.annotations.SystemUIModPack
import sh.anirudhgupta109.pxn.xposed.utils.reflection.ReflectedClass
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.callMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.callStaticMethod
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.findClassIfExists
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.getFloatField
import sh.anirudhgupta109.pxn.xposed.utils.reflection.Reflection.getObjectField

/**
 * Hands the rest of the module the device's thermal readings.
 *
 * SystemUI's `PowerUI` already talks to `IThermalService`, so the pack hooks
 * `PowerUI.start` to grab that service handle, and the static
 * `getTemperature*` helpers then query it on demand - max or average, as
 * Celsius or Fahrenheit per the `TemperatureUnitF` preference. Every query
 * degrades to `-999` when the service is not available yet rather than
 * throwing, because callers (status bar formatting, battery styles) read the
 * value on every refresh.
 *
 * `@ModPackPriority(priority = 1)` loads this pack before the consumers of
 * its statics, so the first refresh already finds the helpers in place.
 */
@SystemUIModPack
@ModPackPriority(priority = 1)
class ThermalProvider(context: Context) : XposedModPack(context) {

	override fun onPreferenceUpdated(vararg key: String?) {
		TemperatureUnitF = Xprefs.getBoolean("TemperatureUnitF", false)
	}

	override fun onPackageLoaded(PRParam: XposedModuleInterface.PackageReadyParam) {
		val PowerUIClass = ReflectedClass.of("com.android.systemui.power.PowerUI")

		PowerUIClass
			.after("start")
			.run { param -> thermalService = getObjectField(param.thisObject, "mThermalService") }
	}

	override fun onSaveHotReloadState(outState: MutableMap<String, Any?>) {
		thermalService?.let { outState["thermalService"] = it }
	}

	override fun onRestoreHotReloadState(savedState: Map<String, Any?>) {
		thermalService = savedState["thermalService"]
	}

	// The preference, the captured service handle and the four query helpers
	// are read by other files through `ThermalProvider.getTemperature*`, so
	// they live together in the companion rather than hanging off an instance.
	companion object {
		const val CPU = 0
		const val GPU = 1
		const val BATTERY = 2
		const val SKIN = 3

		private var TemperatureUnitF = false

		private var thermalService: Any? = null

		@JvmStatic
		fun getTemperatureMaxFloat(type: Int): Float {
			val temperatures = getTemperatures(type)

			val maxValue = floatArrayOf(-999f)

			for (temperature in temperatures) {
				maxValue[0] = Math.max(maxValue[0], getFloatField(temperature, "mValue"))
			}

			if (TemperatureUnitF) {
				maxValue[0] = toFahrenheit(maxValue[0])
			}

			return maxValue[0]
		}

		@JvmStatic
		fun getTemperatureMaxInt(type: Int): Int = Math.round(getTemperatureMaxFloat(type))

		@JvmStatic
		fun getTemperatureAvgFloat(type: Int): Float {
			val temperatures = getTemperatures(type)

			if (temperatures.isNotEmpty()) {
				val totalValue = floatArrayOf(0f)
				for (temperature in temperatures) {
					totalValue[0] += getFloatField(temperature, "mValue")
				}

				var ret = totalValue[0] / temperatures.size

				if (TemperatureUnitF) {
					ret = toFahrenheit(ret)
				}

				return ret
			}
			return -999f
		}

		@JvmStatic
		fun getTemperatureAvgInt(type: Int): Int = Math.round(getTemperatureAvgFloat(type))

		@JvmStatic
		private fun getTemperatures(type: Int): Array<*> {
			if (thermalService == null) {
				thermalService = resolveThermalService()
			}
			return try {
				callMethod(thermalService, "getCurrentTemperaturesWithType", type) as? Array<*> ?: emptyArray<Any?>()
			} catch (ignored: Throwable) {
				emptyArray<Any?>()
			}
		}

		// PowerUI.start leaves mThermalService null when thermal warnings are off.
		@JvmStatic
		private fun resolveThermalService(): Any? = runCatching {
			val binder = callStaticMethod(
				findClassIfExists("android.os.ServiceManager", null),
				"getService",
				"thermalservice",
			) ?: return@runCatching null
			callStaticMethod(
				findClassIfExists("android.os.IThermalService\$Stub", null),
				"asInterface",
				binder,
			)
		}.getOrNull()

		@JvmStatic
		private fun toFahrenheit(celsius: Float): Float = (celsius * 1.8f) + 32f
	}
}
