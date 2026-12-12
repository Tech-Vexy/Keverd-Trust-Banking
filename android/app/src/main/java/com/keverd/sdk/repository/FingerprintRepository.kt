package com.keverd.sdk.repository

import android.content.Context
import com.keverd.sdk.CollectedSignalsSnapshot
import com.keverd.sdk.Config
import com.keverd.sdk.VisitorData
import com.keverd.sdk.api.KeverdApiService
import com.keverd.sdk.api.dto.VisitorDataMapper
import com.keverd.sdk.collector.BehavioralCollector
import com.keverd.sdk.collector.HardwareCollector
import com.keverd.sdk.collector.IntegrityCollector
import com.keverd.sdk.collector.MobileCollector
import com.keverd.sdk.collector.NetworkCollector
import com.keverd.sdk.collector.SessionCollector
import com.keverd.sdk.collector.SoftwareCollector
import com.keverd.sdk.internal.ConsentGuard
import com.keverd.sdk.internal.InstallToken
import com.keverd.sdk.internal.SdkLogger
import com.keverd.sdk.network.ApiErrorMapper
import com.keverd.sdk.network.PayloadCrypto
import com.keverd.sdk.signals.CollectedSignals
import com.keverd.sdk.signals.SignalsBuilder
import com.keverd.sdk.verify.VerifyLoginOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class FingerprintRepository(
    private val context: Context,
    private var config: Config,
    private val api: KeverdApiService,
    private var hasConsent: Boolean,
    private val hardwareCollector: HardwareCollector,
    private val softwareCollector: SoftwareCollector,
    private val networkCollector: NetworkCollector,
    private val sessionCollector: SessionCollector,
    private val behavioralCollector: BehavioralCollector,
    private val mobileCollector: MobileCollector,
    private val integrityCollector: IntegrityCollector,
    private val payloadCrypto: PayloadCrypto,
) {
    fun updateConfig(config: Config) {
        this.config = config
        payloadCrypto.updateConfig(config)
    }

    fun setConsent(granted: Boolean) {
        hasConsent = granted
    }

    fun behavioralCollector(): BehavioralCollector = behavioralCollector

    suspend fun previewCollectedSignals(): CollectedSignalsSnapshot = withContext(Dispatchers.IO) {
        ConsentGuard.requireConsent(config, hasConsent)
        toSnapshot(collectSignals())
    }

    suspend fun getVisitorData(): VisitorData = withContext(Dispatchers.IO) {
        ConsentGuard.requireConsent(config, hasConsent)
        val collected = collectSignals()
        val request = SignalsBuilder.buildRequest(collected)
        SdkLogger.d(config, "Submitting fingerprint to /v2/fingerprint")
        try {
            val response = api.fingerprint(payloadCrypto.seal(request))
            VisitorDataMapper.fromDto(response)
        } catch (e: Exception) {
            throw ApiErrorMapper.fromThrowable(e)
        }
    }

    suspend fun verifyLogin(options: VerifyLoginOptions): VisitorData = withContext(Dispatchers.IO) {
        ConsentGuard.requireConsent(config, hasConsent)
        val collected = collectSignals()
        val request = SignalsBuilder.buildRequest(collected, login = options.login)
        SdkLogger.d(config, "Submitting verify login to /fingerprint/verify/login")
        try {
            val response = api.verifyLogin(payloadCrypto.seal(request))
            VisitorDataMapper.fromDto(response)
        } catch (e: Exception) {
            throw ApiErrorMapper.fromThrowable(e)
        }
    }

    private suspend fun collectSignals(): CollectedSignals = CollectedSignals(
        hardware = hardwareCollector.collect(),
        software = softwareCollector.collect(),
        network = networkCollector.collect(),
        session = sessionCollector.collect(),
        behavioral = behavioralCollector.collect(),
        mobile = mobileCollector.collect(),
        integrity = integrityCollector.collect(),
    )

    private fun toSnapshot(collected: CollectedSignals): CollectedSignalsSnapshot {
        val request = SignalsBuilder.buildRequest(collected)
        val signals = request.signals
        @Suppress("UNCHECKED_CAST")
        fun map(key: String): Map<String, Any?> =
            (signals[key] as? Map<String, Any?>) ?: emptyMap()
        return CollectedSignalsSnapshot(
            hardware = map("hardware"),
            software = map("software"),
            network = map("network"),
            session = map("session"),
            behavioral = map("behavioral"),
            mobile = map("mobile"),
            integrity = map("integrity"),
            metadata = map("_metadata"),
        )
    }

    companion object {
        fun create(context: Context, config: Config, api: KeverdApiService, hasConsent: Boolean): FingerprintRepository {
            val appContext = context.applicationContext
            val prefs = SessionCollector.prefs(appContext)
            return FingerprintRepository(
                context = appContext,
                config = config,
                api = api,
                hasConsent = hasConsent,
                hardwareCollector = HardwareCollector(appContext),
                softwareCollector = SoftwareCollector(appContext),
                networkCollector = NetworkCollector(appContext),
                sessionCollector = SessionCollector(prefs),
                behavioralCollector = BehavioralCollector(),
                mobileCollector = MobileCollector(appContext),
                integrityCollector = IntegrityCollector(appContext),
                payloadCrypto = PayloadCrypto(
                    config = config,
                    installToken = InstallToken.get(appContext),
                ),
            )
        }
    }
}
