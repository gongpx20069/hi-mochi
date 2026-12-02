package com.example.mochi_pet.core.diagnostics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

enum class CheckStatus { PASSED, ATTENTION, NOT_TESTED, DISABLED }
enum class RepairTarget { MODEL, SPEECH, PERMISSIONS }

data class ConfigurationCheck(
    val id: String,
    val title: String,
    val status: CheckStatus,
    val detail: String,
    val repair: RepairTarget? = null,
    val failure: ProviderFailure? = null,
    val durationMillis: Long? = null,
    val stage: String? = null,
    val isActive: Boolean? = null,
)

data class ConfigurationProbe(
    val id: String,
    val title: String,
    val repair: RepairTarget,
    val isActive: Boolean? = null,
    val run: suspend () -> List<ConfigurationCheck>,
)

suspend fun runConfigurationChecks(
    probes: List<ConfigurationProbe>,
    errorMessage: (Exception) -> String,
    onProgress: (String) -> Unit,
    onResult: (List<ConfigurationCheck>) -> Unit,
    timeoutMillis: Long = 15_000,
) {
    for (probe in probes) {
        onProgress(probe.title)
        val start = System.nanoTime()
        val result = try {
            withTimeoutOrNull(timeoutMillis) { probe.run() }
                ?: listOf(ConfigurationCheck(
                    probe.id, probe.title, CheckStatus.ATTENTION,
                    "Check timed out. Verify the connection and try again.", probe.repair,
                    failure = ProviderFailure("timeout",
                        "Check network access, proxy and endpoint availability. No HTTP response was received; credentials and quota have not been verified."),
                ))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            listOf(ConfigurationCheck(
                probe.id, probe.title, CheckStatus.ATTENTION, errorMessage(error), probe.repair,
                failure = providerFailure(error),
            ))
        }
        onResult(result.map { it.copy(
            durationMillis = (System.nanoTime() - start) / 1_000_000,
            isActive = probe.isActive ?: it.isActive,
        ) })
    }
}
