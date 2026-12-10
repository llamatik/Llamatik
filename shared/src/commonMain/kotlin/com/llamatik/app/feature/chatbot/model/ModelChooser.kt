package com.llamatik.app.feature.chatbot.model

import com.llamatik.app.platform.DeviceKind
import com.llamatik.app.platform.DeviceProfile

/** A catalog model judged against a device. [fits] is false when it needs more than the device can give. */
data class ModelRecommendation(
    val model: LlamaModel,
    val requiredMb: Long,
    val budgetMb: Long,
    val fits: Boolean,
)

/**
 * Picks the text model to download first for a device.
 *
 * Only models that can run the agent are considered (rated recommended or basic), and never one whose
 * license restricts commercial use (or, in a browser, one that is split into several files). Among those that fit, the better agent rating wins, then the larger
 * model, since within the allow-list size follows quality.
 *
 * "Fits" follows the estimate used by canirun.ai: the weights take their file size plus 10%, and the
 * runtime and context take another 0.5 GB. The device offers only part of its memory, because the system
 * ends apps that use too much: about a third on phones, half on a desktop, and 60% where the GPU shares
 * the main memory (Apple Silicon). A browser also has a hard ceiling, since its memory is limited and
 * generation is slow without a GPU.
 *
 * Speed is not estimated here: that would need a table of GPU memory bandwidth. A model that turns out
 * to be slow can be replaced from the Models screen.
 */
object ModelChooser {
    private const val WEIGHTS_OVERHEAD = 1.10
    private const val RUNTIME_OVERHEAD_MB = 500L
    private const val DISK_MARGIN = 1.2
    private const val WEB_CAP_MB = 2_500L

    private const val PHONE_SHARE = 0.35
    private const val WEB_SHARE = 0.30
    private const val DESKTOP_SHARE = 0.50
    private const val UNIFIED_SHARE = 0.60

    /** Assumed when the platform cannot say how much memory there is. */
    private const val PHONE_RAM_MB = 4_096L
    private const val WEB_RAM_MB = 4_096L
    private const val DESKTOP_RAM_MB = 8_192L

    fun budgetMb(profile: DeviceProfile): Long {
        val ram = profile.totalRamMb ?: when (profile.kind) {
            DeviceKind.Phone -> PHONE_RAM_MB
            DeviceKind.Web -> WEB_RAM_MB
            DeviceKind.Desktop -> DESKTOP_RAM_MB
        }
        val share = when (profile.kind) {
            DeviceKind.Phone -> PHONE_SHARE
            DeviceKind.Web -> WEB_SHARE
            DeviceKind.Desktop -> if (profile.unifiedMemory) UNIFIED_SHARE else DESKTOP_SHARE
        }
        val budget = (ram * share).toLong()
        return if (profile.kind == DeviceKind.Web) minOf(budget, WEB_CAP_MB) else budget
    }

    fun requiredMb(model: LlamaModel): Long = requiredMb(model.sizeMb)

    fun requiredMb(sizeMb: Int): Long = (sizeMb * WEIGHTS_OVERHEAD).toLong() + RUNTIME_OVERHEAD_MB

    /** Whether files of [sizeMb] fit the device's memory budget and free disk. */
    fun fits(profile: DeviceProfile, sizeMb: Int): Boolean =
        requiredMb(sizeMb) <= budgetMb(profile) && (profile.freeDiskMb?.let { sizeMb * DISK_MARGIN <= it } ?: true)

    /** Models that can be a default: text models that can run the agent and may be used commercially. */
    fun candidates(models: List<LlamaModel>, kind: DeviceKind): List<LlamaModel> = models.filter {
        (it.agentSupport == AgentSupport.Recommended || it.agentSupport == AgentSupport.Basic) &&
            !it.restrictedLicense && !it.isVlm && it.sdCapability == null &&
            // The browser keeps models in a key-value store by name and cannot keep several files together.
            !(it.isSplit && kind == DeviceKind.Web)
    }

    /**
     * All candidates, best first: the ones that fit, by agent rating then size, followed by the ones that
     * do not, smallest first (so something is offered even on a very small device).
     */
    fun rank(profile: DeviceProfile, models: List<LlamaModel>): List<ModelRecommendation> {
        val budget = budgetMb(profile)
        val judged = candidates(models, profile.kind).map { model ->
            val required = requiredMb(model)
            val diskOk = profile.freeDiskMb?.let { model.sizeMb * DISK_MARGIN <= it } ?: true
            ModelRecommendation(model, required, budget, fits = required <= budget && diskOk)
        }
        val fitting = judged.filter { it.fits }
            .sortedWith(compareByDescending<ModelRecommendation> { it.model.agentSupport == AgentSupport.Recommended }
                .thenByDescending { it.model.sizeMb })
        val tooBig = judged.filter { !it.fits }.sortedBy { it.model.sizeMb }
        return fitting + tooBig
    }

    fun recommend(profile: DeviceProfile, models: List<LlamaModel>): ModelRecommendation? =
        rank(profile, models).firstOrNull()
}
