package io.github.velasquez_ldr.apx

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class ApxAdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        Container.setup(context)
    }
}
