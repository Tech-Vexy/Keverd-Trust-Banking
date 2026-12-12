package com.keverd.sdk

import android.app.Activity
import android.content.Context
import android.widget.EditText
import com.keverd.sdk.network.ApiErrorMapper
import com.keverd.sdk.repository.FingerprintRepository
import com.keverd.sdk.verify.VerifyLoginOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Public entry point for the Keverd Android SDK.
 */
object Keverd {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var repository: FingerprintRepository? = null

    @JvmStatic
    fun init(context: Context, config: Config): Keverd {
        val api = com.keverd.sdk.network.KeverdHttpClientFactory.createApi(config) { config.apiKey }
        val hasConsent = !config.consentRequired
        repository = FingerprintRepository.create(context, config, api, hasConsent)
        return this
    }

    @JvmStatic
    fun setConsent(granted: Boolean) {
        requireInitialized().setConsent(granted)
    }

    @JvmStatic
    suspend fun previewCollectedSignals(): CollectedSignalsSnapshot =
        requireInitialized().previewCollectedSignals()

    @JvmStatic
    suspend fun getVisitorData(): VisitorData = requireInitialized().getVisitorData()

    @JvmStatic
    suspend fun verifyLogin(options: VerifyLoginOptions): VisitorData =
        requireInitialized().verifyLogin(options)

    @JvmStatic
    fun createTouchListener() =
        requireInitialized().behavioralCollector().createTouchListener()

    /** Attaches touch monitoring to the activity window for kinematic behavioral signals. */
    @JvmStatic
    fun attachBehavioralMonitoring(activity: Activity) {
        requireInitialized().behavioralCollector().attachToActivity(activity)
    }

    /** Attaches keystroke monitoring to an EditText for typing dwell/flight signals. */
    @JvmStatic
    fun attachToEditText(editText: EditText) {
        requireInitialized().behavioralCollector().attachToEditText(editText)
    }

    @JvmStatic
    fun getVisitorData(onResult: (Result) -> Unit) {
        mainScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { getVisitorData() }
                onResult(Result.Success(data))
            } catch (e: KeverdError) {
                onResult(
                    when (e.code) {
                        KeverdError.Code.CONSENT_REQUIRED -> Result.ConsentRequired
                        else -> Result.Error(e)
                    },
                )
            } catch (e: Exception) {
                onResult(Result.Error(ApiErrorMapper.fromThrowable(e)))
            }
        }
    }

    private fun requireInitialized(): FingerprintRepository =
        repository ?: throw KeverdError.notInitialized()
}
