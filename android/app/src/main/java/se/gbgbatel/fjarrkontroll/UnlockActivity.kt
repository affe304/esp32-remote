package se.gbgbatel.fjarrkontroll

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Osynlig aktivitet som tänder skärmen och tar bort låsskärmen när det går utan PIN
 * (svep-lås eller när telefonen hålls upplåst av Smart Lock / Extend Unlock).
 * Med PIN-lås visas aldrig PIN-rutan – då spelar appen upp i bakgrunden i stället.
 */
class UnlockActivity : Activity() {

    companion object {
        @Volatile private var pending: CompletableDeferred<Boolean>? = null

        /** Telefonen är låst med PIN/mönster/fingeravtryck (och inte upplåst av Smart Lock). */
        fun securelyLocked(ctx: Context): Boolean {
            val km = ctx.getSystemService(KeyguardManager::class.java)
            return km.isKeyguardLocked && km.isDeviceLocked
        }

        /** true = skärmen är på och olåst, så appar kan öppnas. */
        suspend fun unlock(ctx: Context, force: Boolean = false): Boolean {
            val km = ctx.getSystemService(KeyguardManager::class.java)
            val pm = ctx.getSystemService(PowerManager::class.java)
            if (!km.isKeyguardLocked && pm.isInteractive) return true
            // Val i appen: tänd aldrig skärmen och lås aldrig upp. Då spelar appen i bakgrunden i stället.
            if (!force && !AppPrefs(ctx).wakeScreen) return false
            if (km.isDeviceLocked) return false
            val d = CompletableDeferred<Boolean>()
            pending = d
            try {
                ctx.startActivity(
                    Intent(ctx, UnlockActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                )
            } catch (_: Exception) { pending = null; return false }
            val ok = withTimeoutOrNull(4000) { d.await() } ?: false
            pending = null
            return ok
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) { done(true); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = done(true)
            override fun onDismissError() = done(false)
            override fun onDismissCancelled() = done(false)
        })
    }

    private fun done(ok: Boolean) {
        pending?.complete(ok)
        finish()
        overridePendingTransition(0, 0)
    }
}
