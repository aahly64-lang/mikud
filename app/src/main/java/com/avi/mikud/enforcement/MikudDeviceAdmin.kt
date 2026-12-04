package com.avi.mikud.enforcement

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.avi.mikud.R
import kotlinx.coroutines.launch

/**
 * Device admin with no policies at all: its only effect is that Android won't uninstall Mikud until
 * this is switched off in Settings (a screen Mikud guards while a block is running).
 */
class MikudDeviceAdmin : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        val pending = goAsync()
        val pc = dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, ParentControlEntryPoint::class.java).parentControl()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { pc.report("admin_off_try"); pending.finish() }
        return context.getString(R.string.admin_disable_warning)
    }

    companion object {
        fun component(ctx: Context) = ComponentName(ctx, MikudDeviceAdmin::class.java)
        fun isActive(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)?.isAdminActive(component(ctx)) == true
        fun activateIntent(ctx: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(ctx))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, ctx.getString(R.string.admin_explanation))
    }
}
