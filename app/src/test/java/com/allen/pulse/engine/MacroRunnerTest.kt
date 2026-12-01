package com.allen.pulse.engine

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class MacroRunnerTest {
    @Test fun stopOnFailure()= runBlocking {
        var count=0
        val ran=MacroRunner().run(listOf(Step("one"),Step("two")),true,{true}) { _,_->count++; false }
        assertEquals(1,count); assertEquals(1,ran)
    }
    @Test fun continueOnFailureAndConditions()= runBlocking {
        val ran=MacroRunner().run(listOf(Step("one"),Step("two",condition="Locked"),Step("three")),false,{ it=="Always" }) { _,_->false }
        assertEquals(2,ran)
    }
    @Test fun recursiveRejectedBeforeAnyExecution()= runBlocking {
        var count=0
        try { MacroRunner().run(listOf(Step("one"),Step("macro.1")),false,{true}) { _,_->count++; true }; fail() } catch(_: IllegalArgumentException) { }
        assertEquals(0,count)
    }
    @Test fun cancellationDuringDelay()= runBlocking {
        var count=0
        val job=launch { MacroRunner().run(listOf(Step("one",delayMillis=1000)),false,{true}) { _,_->count++; true } }
        yield(); job.cancelAndJoin(); assertEquals(0,count)
    }
    @Test fun boundedSteps()=runBlocking {
        try { MacroRunner().run(List(33) { Step("none") },false,{true}) { _,_->true }; fail() } catch(_: IllegalArgumentException) { }
    }
}
