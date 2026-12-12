package com.keverd.sdk

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @deprecated Use [Keverd] instead. Kept for backward compatibility with 1.0.x integrators.
 */
@Deprecated(
    message = "Use Keverd.init() and Keverd.getVisitorData()",
    replaceWith = ReplaceWith("Keverd"),
)
class KeverdFingerprint private constructor() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun setConsent(granted: Boolean) = Keverd.setConsent(granted)

    @Deprecated("Use Keverd.getVisitorData()")
    fun submit(userId: String, onResult: (Result) -> Unit) {
        scope.launch {
            try {
                val data = withContext(Dispatchers.IO) { Keverd.getVisitorData() }
                onResult(Result.Success(data))
            } catch (e: KeverdError) {
                onResult(
                    when (e.code) {
                        KeverdError.Code.CONSENT_REQUIRED -> Result.ConsentRequired
                        else -> Result.Error(e)
                    },
                )
            } catch (e: Exception) {
                onResult(Result.Error(com.keverd.sdk.network.ApiErrorMapper.fromThrowable(e)))
            }
        }
    }

    companion object {
        @JvmStatic
        fun init(context: Context, config: Config): KeverdFingerprint {
            Keverd.init(context, config)
            return KeverdFingerprint()
        }
    }
}
