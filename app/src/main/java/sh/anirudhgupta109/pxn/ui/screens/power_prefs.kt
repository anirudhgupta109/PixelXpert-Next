package sh.anirudhgupta109.pxn.ui.screens

import sh.anirudhgupta109.pxn.R
import sh.anirudhgupta109.pxn.ui.prefs.PrefScreen
import sh.anirudhgupta109.pxn.ui.prefs.node.Category
import sh.anirudhgupta109.pxn.ui.prefs.node.Illustration
import sh.anirudhgupta109.pxn.ui.prefs.node.SliderPref
import sh.anirudhgupta109.pxn.ui.prefs.node.SwitchPref

val power_prefs: PrefScreen = PrefScreen(
	key = "power_prefs",
	nodes = listOf(
		Illustration(key = "power_illustration", lottieRawRes = R.raw.power, ignore = true),
		Category(
			title = R.string.power_charging_category,
			ignore = true,
			children = listOf(
				SliderPref(
					key = "FastChargingWattage",
					title = R.string.fast_charging_threshold_title,
					default = "5",
					min = 5f,
					max = 50f,
					step = 5f,
					valueCount = 1,
				),
				SwitchPref(
					key = "advancedPowerMenu",
					title = R.string.advanced_power_menu_title,
					default = "false",
					summaryOn = R.string.general_on,
					summaryOff = R.string.general_off,
				),
			),
		),
		Category(
			title = R.string.power_flashlight_category,
			ignore = true,
			children = listOf(
				SwitchPref(
					key = "enable_high_brightness_flashlight",
					title = R.string.enable_high_brightness_flashlight_title,
					summary = R.string.enable_high_brightness_flashlight_summary,
					default = "false",
				),
				SwitchPref(
					key = "AnimateFlashlight",
					title = R.string.flashlight_fade_effect,
					default = "false",
					summaryOn = R.string.general_on,
					summaryOff = R.string.general_off,
				),
			),
		),
	),
)
