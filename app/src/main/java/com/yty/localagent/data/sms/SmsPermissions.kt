package com.yty.localagent.data.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.Locale

data class SmsPermissionState(
    val readSms: Boolean,
    val receiveSms: Boolean,
    val sendSms: Boolean,
) {
    /** M1 的列表/摘要只依赖 READ_SMS。 */
    val canReadHistory: Boolean get() = readSms

    /** RECEIVE_SMS 决定新短信能不能实时入库。 */
    val canReceiveLive: Boolean get() = receiveSms

    /** SEND_SMS 到 M3 才用，不阻塞 M1。 */
    val canSend: Boolean get() = sendSms
}

enum class RomHint {
    MIUI,
    COLOR_OS,
    EMUI,
    ORIGIN_OS,
    ONE_UI,
}

object SmsPermissions {

    val required: Array<String> = arrayOf(
        Manifest.permission.READ_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.SEND_SMS,
    )

    fun state(context: Context): SmsPermissionState = SmsPermissionState(
        readSms = granted(context, Manifest.permission.READ_SMS),
        receiveSms = granted(context, Manifest.permission.RECEIVE_SMS),
        sendSms = granted(context, Manifest.permission.SEND_SMS),
    )

    /** Android 13 起 READ_SMS / SEND_SMS 属于受限权限，必须先允许受限设置。 */
    fun needsRestrictedSettingsStep(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun romHint(): RomHint? {
        val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase(Locale.US)
        return when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> RomHint.MIUI
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> RomHint.COLOR_OS
            brand.contains("huawei") || brand.contains("honor") -> RomHint.EMUI
            brand.contains("vivo") || brand.contains("iqoo") -> RomHint.ORIGIN_OS
            brand.contains("samsung") -> RomHint.ONE_UI
            else -> null
        }
    }

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
