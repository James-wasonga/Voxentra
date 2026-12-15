package com.voxentra.provider.mpesa

import android.content.Context
import com.voxentra.core.interaction.AdapterResult
import com.voxentra.core.interaction.DeviceInteraction

/** [PackageOps] backed by the documented PackageManager/launcher-intent mechanisms. */
class AndroidPackageOps(context: Context) : PackageOps {
    private val device = DeviceInteraction(context)
    override fun isInstalled(pkg: String) = device.isInstalled(pkg)
    override fun hasLauncher(pkg: String) = device.hasLauncher(pkg)
    override fun launch(pkg: String): AdapterResult = device.launch(pkg)
}
