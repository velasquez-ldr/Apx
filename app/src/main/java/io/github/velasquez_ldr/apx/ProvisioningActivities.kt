package io.github.velasquez_ldr.apx

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle

/** El asistente de Android pregunta qué tipo de aprovisionamiento queremos: perfil de trabajo. */
class ProvisioningModeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setResult(
                RESULT_OK,
                Intent().putExtra(
                    DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                    DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE,
                ),
            )
        }
        finish()
    }
}

/** Último paso del asistente, ya dentro del contenedor: lo dejamos configurado. */
class PolicyComplianceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Container.setup(this)
        setResult(RESULT_OK)
        finish()
    }
}
