**6.1.7**  
- Allow hiding desktop app handle for tablets (and foldables)
- Re-organize the app menus into a cleaner layout (I hated how everything was getting dumped into Miscellaneous)
- Fix keyboard cursor controls being stuck on screen (also re-wrote the mod into a nicer approach)
- Add double tap gesture on Pixel Launcher home screen
- Fix power menu crashing SystemUI on some builds
- Fix system hang -> soft reboot on combinations of screen off gestures and high brightness flash
- Fix in-app language selection override (the default is still system language)
- Bringup QS Tile title and summary text scaling for A17

**6.1.6**  
- Some minor fixes for notification icon limit on AOD
- Fully rework "Turn off screen on flat surface" and allow configuration of laying flat -> screen off time
- Fix double press power gesture on screen on locking device when unlocked
- Fix screen flicker when using screen off gestures on power button
- Fix Quick QS panel pulldown gesture being inconsistent

**6.1.5**  
- Remove depth effect wallpaper (Use alternatives like https://github.com/Mahmud0808/XMorphClock made by the original co-creator of the depth effect mod in PX)
- Decouple ongoing activity chip from the clock container (this was a complicated fix but glad that I found a way to achieve it)
- Fix vibrate on call connect/disconnect
- Fix screen capture on apps that block it
- Fix volume QS tile long click and adapt to newer SysUI implementation
- Fix forced taskbar support
- Add QPR3 Beta to the flashable builds (there are still no guaraantees of it working perfectly, proceed with caution)
- Fix notification icon limit on AOD
- Remove lockscreen clock area custom text (it is no longer possible to achieve this)

**6.1.4**  
- Fix right position for statusbar clock (all three positions work now!)
- Fix double tap, single tap to ambient wake and other lockscreen gestures (like tap and hold for torch) and made it more version agnostic
- Hot reload fixes in preparation for the Magisk-less PX-N setup
- Fix notification icon limit (NOTE: if the camera cutout comes in the way, it won't go past it, it is intentional. Use the ignore camera cutout option in misc if you want it to ignore)

**6.1.3**  
- Add keyboard cursor control while keyboard is open and match the colour of navbar pill
- Allow customization of QS footer build number
- Allow customization of position of media player, brightness slider and QS Tiles
- Fix some bottom brightness slider glitches
- New translations! ( contribute on https://crowdin.com/project/pixelxpert-next )

**6.1.2**  
- Allow the battery bar page to open (the code existed I just forgot to hook it into the menus)
- Make QS (and QQS) time/date/battery taps open to clock/calendar/battery-usage
- Add option to hide the back and language selector in keyboard navbar
- Remove arbitrary systemui restart every time the system boots up (it'll now restart only when it needs to)
- Transition from libxposed api 101 to 102 (making future updates easier and adding all xposed features) (read more: https://t.me/s/PixelXpert_Github/1155)
- Remove KSU (and KSU-Next) hooks since they were dead code
- New translations! ( contribute on https://crowdin.com/project/pixelxpert-next )

**6.1.1**  
- Fix QQS row count customization in Sept/Oct stable [cp2a/cp3a]
- Remove PX-N flashlight QS tile (Google has a nicer version in the OS already)
- Fix flashlight fade effect
- Fix log spam for profile switch broadcast
- Add toggle to block sensitive QS tiles and power menu in lockscreen
- We are back on crowdin!! please bring your translations in! [ https://crowdin.com/project/pixelxpert-next ]
- Re-add the colour customization of network traffic on statusbar
- Different implementation of statusbar clock so that the time on QS stays stock and we can resize individual elements of the clock. Read more on: https://t.me/s/PixelXpert_Github/1135
- Fix some compatibility with iconify [I STILL DONT SUPPORT USAGE OF OTHER MODS ALONGSIDE!!]
- Fix disabling of back gesture for gesture navigation
- Improve PX-N app animations
- Fix pin being scrambled in non-lockscreen pin entry screens (applocks, sim pin entries, etc.)
- Group PX-N app items into categories and add an optional Google Settings style UI (I personally still like our monet implementation more)
- Remove a lot of dead code, duplicate implementations and overloaded implementations with a more streamlined (and extensible) approach
- Add an adaptive brightness icon next to the brightness slider [are we back on GravityBox???]

**6.1.0**  
- Bringup the new PixelXpert-Next app (a full rewrite and bringup in kotlin (including the lsposed backend) + jetpack compose + Material 3 Expressive (respects your system's colours))
- Fix UI glitches when "Close quick settings with one swipe" is enabled
- Fix custom statusbar icon visibility (volte/vowifi)

**6.0.9**  
- Add high brightness flash QS tile and allow for gestures to utilize this high brightness mode
- Fix multiple hooks into carrier text causing a memory leak
- Add bottom brightness slider and persistent brightness slider in collapsed quick settings [thanks to DrDisagree for the patches!]

**6.0.8**  
- Switch PX-N from a system priv-app to a user app
- Add caffeine QS tile

**6.0.7**  
- Optimize Magisk install scripts and remove unnecessary files/functions for KSU/APatch
- Fix shuffle pin for compose keyguard (the one on android betas and the new September Stable)
- Use the inbuilt easy unlock for all pin lengths (system one restricts it for only >=6 digits)

**6.0.6**  
- Fix hiding statusbar icons (NOTE: some icons are now in jetpack compose and can not be hidden)
- Fix Quick QS Panel pulldown gesture
- Fix notification default expansion

**6.0.5**  
- Fix Network Traffic not working on mid-right location for A17 September Stable

**6.0.4**  
- Add back missing leading 0 in 24 hour clock (i seriously don't know why Google removed it)
- Add back support for custom text variables in QPR clock (jetpack compose clock)
- Fix network traffic disappearing occasionally
- Fix carrier label on lockscreen on QPR2 Beta 5
- Fix charging statistics on lockscreen for QPR2 Beta 5
- Fix expand/collapse notifications

**6.0.3**  
- Allow to pin a port for wireless debugging (adb) - still adheres to the secure latest TLS standard
- Fix clock repositioning on Android 17 (center clock works too!)
- Add option to move clock to second row when multi row notifications are enabled
- New icon! (inspired by KSU-Next for obvious reasons)
- Fix some log spam

**6.0.2**  
- Fix Pixel Build Number compatibility filter
- Fix immediate lock on double tap to sleep anywhere

**6.0.1**  
- Add Magisk support
- Ensure LSPosed hooks to SystemUI

**6.0.0**  
- Its PixelXpert-Next time!
- Support now for Android 17QPR1
- Resolve Android 17QPR1 background camera restrictions + power button detection  
- xposed: Rectify scope list for Android system  
- RecordingMessage: Suppress call-{recording,notes} TTS  
- Fix lockscreen double tap to sleep gesture support
