package com.voxentra.provider.mpesa

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.voxentra.core.interaction.AdapterResult
import com.voxentra.core.interaction.DeviceInteraction
import java.security.MessageDigest

/** [PackageOps] backed by the documented PackageManager/launcher-intent mechanisms. */
class AndroidPackageOps(private val context: Context) : PackageOps {
    private val device = DeviceInteraction(context)
    override fun isInstalled(pkg: String) = device.isInstalled(pkg)
    override fun hasLauncher(pkg: String) = device.hasLauncher(pkg)
    override fun launch(pkg: String, freshTask: Boolean): AdapterResult = device.launch(pkg, freshTask)

    override fun trust(pkg: String): PackageTrust? = runCatching {
        val pm = context.packageManager
        val ai = pm.getApplicationInfo(pkg, 0)
        val installer = if (Build.VERSION.SDK_INT >= 30) {
            pm.getInstallSourceInfo(pkg).installingPackageName
        } else {
            @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
        }
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
            val sigs = if (info == null) emptyArray() else if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            sigs.orEmpty().map { it.toByteArray() }
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures.orEmpty().map { it.toByteArray() }
        }
        val md = MessageDigest.getInstance("SHA-256")
        PackageTrust(
            installer = installer,
            debuggable = (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            signingSha256 = certs.joinToString(",") { c -> md.digest(c).joinToString("") { "%02x".format(it) } }.ifEmpty { null },
        )
    }.getOrNull()
}
