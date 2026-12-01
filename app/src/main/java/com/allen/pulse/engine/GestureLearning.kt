package com.allen.pulse.engine

enum class LearningResult { EMPTY, DUPLICATE, REPEAT, CONFIRMED }

/** Requires two matching captures before a signal can be assigned to an action. */
object GestureLearning {
    fun evaluate(signal: String?, previous: String?, saved: Collection<String>): LearningResult {
        val normalized=signal?.let(Fingerprint::toSignal) ?: return LearningResult.EMPTY
        if(saved.any { Fingerprint.toSignal(it)==normalized }) return LearningResult.DUPLICATE
        if(previous?.let(Fingerprint::toSignal)!=normalized) return LearningResult.REPEAT
        return LearningResult.CONFIRMED
    }
}
