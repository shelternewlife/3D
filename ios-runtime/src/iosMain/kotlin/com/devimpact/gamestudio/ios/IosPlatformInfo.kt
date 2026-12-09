package com.devimpact.gamestudio.ios

import platform.UIKit.UIDevice

/** Runtime platform facts used by the native iOS host and diagnostics. */
object IosPlatformInfo {
    val systemName: String get() = UIDevice.currentDevice.systemName
    val systemVersion: String get() = UIDevice.currentDevice.systemVersion
    val model: String get() = UIDevice.currentDevice.model
    val idiom: String get() = when (UIDevice.currentDevice.userInterfaceIdiom) {
        0L -> "unspecified"
        1L -> "phone"
        2L -> "pad"
        3L -> "tv"
        4L -> "carPlay"
        5L -> "mac"
        else -> "unknown"
    }
}
