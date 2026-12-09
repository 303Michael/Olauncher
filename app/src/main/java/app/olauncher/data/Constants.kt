package app.olauncher.data

object Constants {

    object Key {
        const val FLAG = "flag"
        const val ANIM = "anim"
            const val LETTER = "letter"
    }

    object Dialog {
        const val HIDDEN = "HIDDEN"
        const val KEYBOARD = "KEYBOARD"
    }

//    const val THEME_MODE_DARK = 0
//    const val THEME_MODE_LIGHT = 1
//    const val THEME_MODE_SYSTEM = 2

    const val FLAG_LAUNCH_APP = 100
    const val FLAG_HIDDEN_APPS = 101
    const val FLAG_PICK_GRID = 300
    const val FLAG_PICK_DOCK = 301

    const val FLAG_SET_SWIPE_LEFT_APP = 11
    const val FLAG_SET_SWIPE_RIGHT_APP = 12

    const val REQUEST_CODE_LAUNCHER_SELECTOR = 678
    const val REQUEST_CODE_CONFIGURE_WIDGET = 667

    const val ONE_HOUR_IN_MILLIS = 3600000L
    const val ONE_MINUTE_IN_MILLIS = 60000L

    const val MIN_ANIM_REFRESH_RATE = 30f

    const val URL_DUCK_SEARCH = "https://duck.co/?q="

    const val DIGITAL_WELLBEING_PACKAGE_NAME = "com.google.android.apps.wellbeing"
    const val DIGITAL_WELLBEING_SAMSUNG_PACKAGE_NAME = "com.samsung.android.forest"
}