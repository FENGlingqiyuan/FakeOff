package com.deepseek.fakeoff.admin

import android.app.admin.DeviceAdminReceiver

/**
 * Empty device-admin receiver. The app only becomes device owner when the user explicitly
 * provisions it (normally through Shizuku). It requests no legacy admin policies at all.
 */
class FakeOffAdminReceiver : DeviceAdminReceiver()
