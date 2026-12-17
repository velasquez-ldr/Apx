package io.github.velasquez_ldr.apx

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch

/** Ajustes de privacidad del contenedor. Se ejecuta dentro del contenedor. */
class PrivacyActivity : AppCompatActivity() {

    private lateinit var lockStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (!Container.isInside(this)) return finish()
        setContentView(R.layout.activity_privacy)
        findViewById<View>(R.id.root).applySystemBarPadding()

        lockStatus = findViewById(R.id.lock_status)
        // ACTION_SET_NEW_PASSWORD lanzado desde el contenedor configura su bloqueo propio.
        findViewById<View>(R.id.lock_setup).setOnClickListener {
            startActivity(Intent(DevicePolicyManager.ACTION_SET_NEW_PASSWORD))
        }
        findViewById<View>(R.id.lock_now).setOnClickListener {
            runCatching { Container.dpm(this).lockNow() }
        }

        val rules = findViewById<ViewGroup>(R.id.rules)
        addRule(rules, Privacy.Rule.HIDE_CONTACTS, R.string.rule_contacts, R.string.rule_contacts_body)
        addRule(rules, Privacy.Rule.BLOCK_CLIPBOARD, R.string.rule_clipboard, R.string.rule_clipboard_body)
        addRule(rules, Privacy.Rule.BLOCK_SHARING, R.string.rule_sharing, R.string.rule_sharing_body)
        addRule(rules, Privacy.Rule.BLOCK_SCREENSHOTS, R.string.rule_screenshots, R.string.rule_screenshots_body)
        addRule(rules, Privacy.Rule.HIDE_NOTIFICATIONS, R.string.rule_notifications, R.string.rule_notifications_body)

        val protection = findViewById<ViewGroup>(R.id.rules_protection)
        addRule(protection, Privacy.Rule.QUARANTINE, R.string.rule_quarantine, R.string.rule_quarantine_body)
        addRule(protection, Privacy.Rule.SYSTEM_ACCESSIBILITY_ONLY, R.string.rule_accessibility, R.string.rule_accessibility_body)
        addRule(protection, Privacy.Rule.BLOCK_OVERLAYS, R.string.rule_overlays, R.string.rule_overlays_body)
        addRule(protection, Privacy.Rule.SYSTEM_KEYBOARDS_ONLY, R.string.rule_keyboards, R.string.rule_keyboards_body)
        addRule(protection, Privacy.Rule.BLOCK_VPN, R.string.rule_vpn, R.string.rule_vpn_body)
    }

    override fun onResume() {
        super.onResume()
        if (::lockStatus.isInitialized) {
            lockStatus.setText(if (Privacy.hasOwnLock(this)) R.string.lock_on else R.string.lock_off)
        }
    }

    private fun addRule(parent: ViewGroup, rule: Privacy.Rule, title: Int, body: Int) {
        val row = layoutInflater.inflate(R.layout.item_switch, parent, false)
        row.findViewById<TextView>(R.id.title).setText(title)
        row.findViewById<TextView>(R.id.body).setText(body)
        val toggle = row.findViewById<MaterialSwitch>(R.id.toggle)
        toggle.isChecked = Privacy.isEnabled(this, rule)
        toggle.setOnCheckedChangeListener { _, checked ->
            Privacy.setEnabled(this, rule, checked)
            val applied = Privacy.isEnabled(this, rule)
            if (applied != checked) {
                // Android rechazó la regla (algunas no las admite este teléfono o este tipo de perfil).
                Toast.makeText(this, R.string.rule_unsupported, Toast.LENGTH_LONG).show()
                toggle.isChecked = applied
            }
        }
        row.setOnClickListener { toggle.toggle() }
        parent.addView(row)
    }
}
