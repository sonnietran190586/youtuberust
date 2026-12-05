package com.youtuberust.android

import android.app.admin.DeviceAdminReceiver

/** Used solely so sleep timer / 1-min pause-to-bg-play can lock the screen immediately. */
class SleepAdminReceiver : DeviceAdminReceiver()
