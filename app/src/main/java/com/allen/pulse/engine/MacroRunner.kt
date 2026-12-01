package com.allen.pulse.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

data class Step(val action: String,val parameter: String="",val delayMillis: Long=0,val condition: String="Always")
/** Bounded, cancellable runner; nested macros and last-action recursion are rejected before execution. */
class MacroRunner {
    suspend fun run(steps: List<Step>,stopOnFailure: Boolean,condition: (String)->Boolean,
                    execute: suspend (String,String)->Boolean): Int {
        require(steps.size in 1..32)
        require(steps.all { !it.action.startsWith("macro.") && it.action!="internal.repeat" && it.delayMillis in 0..30_000 })
        var executed=0
        for(step in steps) {
            currentCoroutineContext().ensureActive()
            delay(step.delayMillis)
            if(!condition(step.condition)) continue
            val success=execute(step.action,step.parameter); executed++
            if(!success && stopOnFailure) break
        }
        return executed
    }
}
