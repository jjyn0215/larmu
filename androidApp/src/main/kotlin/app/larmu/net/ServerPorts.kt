package app.larmu.net

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceRow

// M10 L9: the server-backed ports are :shared:appcore's (the desktop runs the same); Android keeps its names.
typealias AndroidGroupsPort = AccountGroupsPort
typealias AndroidGroupSchedulePort = AccountGroupSchedulePort
typealias AndroidDevicesPort = AccountDevicesPort

/** 기기 with this phone or tablet as its own row. */
fun AndroidDevicesPort(context: Context, network: AppGraph): AccountDevicesPort =
    AccountDevicesPort(androidThisDevice(context.applicationContext), network, debugBuild = app.larmu.BuildConfig.DEBUG)

/** This installation as the devices screen shows it before the server's list: the model, phone or tablet, the Android version. */
fun androidThisDevice(context: Context): DeviceRow {
    val c = context.resources.configuration
    val tablet = c.smallestScreenWidthDp >= 600 || c.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK >= Configuration.SCREENLAYOUT_SIZE_LARGE
    return DeviceRow("this", DeviceIdentity.name(context) ?: Build.MODEL, if (tablet) DeviceKind.TABLET else DeviceKind.PHONE, "Android ${Build.VERSION.RELEASE}", current = true, receiving = true)
}
