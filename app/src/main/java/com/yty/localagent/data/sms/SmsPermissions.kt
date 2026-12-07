package com.yty.localagent.data.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * M1 只需要 READ_SMS：收件箱在用户进入时补拉，不做后台监听。
 * SEND_SMS 到 M3 发回复时再请求；RECEIVE_SMS 随实时监听一起推迟。
 */
data class SmsPermissionState(val readSms: Boolean) {
    val canReadHistory: Boolean get() = readSms
}

enum class RomHint {
    MIUI,
    COLOR_OS,
    EMUI,
    ORIGIN_OS,
    ONE_UI,
}

object SmsPermissions {

    val required: Array<String> = arrayOf(Manifest.permission.READ_SMS)

    fun state(context: Context): SmsPermissionState = SmsPermissionState(
        readSms = granted(context, Manifest.permission.READ_SMS),
    )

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
