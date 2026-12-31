package com.henry.kite.service

import android.service.notification.NotificationListenerService

/** Authorizes Android's active media-session API. Kite does not read notification contents. */
class CastMediaListener : NotificationListenerService()
