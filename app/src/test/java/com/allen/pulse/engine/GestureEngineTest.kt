package com.allen.pulse.engine

import org.junit.Assert.*
import org.junit.Test

class GestureEngineTest {
    @Test fun recordedSlowSequenceExecutesAtTheSamePace() {
        val events=tap(87)+tap(87,750)
        val timing=Timing(click=800,hold=1700)
        val recorder=GestureEngine().apply { recording=true }
        events.forEach(recorder::offer)
        val saved=recorder.finishRecording()!!.fingerprint
        val runtime=GestureEngine(timing).apply { bindings=listOf(Binding(42,saved)) }
        assertEquals(42L,events.flatMap(runtime::process).single().matched)
    }
    @Test fun missingReleaseExecutesAndDoesNotBlockNextGesture() {
        val runtime=GestureEngine().apply { bindings=listOf(Binding(42,"NEXT")) }
        runtime.process(Input(87,true,100))
        assertEquals(4000L,runtime.remainingTimeout(100))
        assertEquals(42L,runtime.tick(4100)?.matched)
        assertFalse(runtime.pending)
        assertEquals(42L,tap(87,5000).flatMap(runtime::process).single().matched)
    }
    private fun tap(key: Int = 79, at: Long = 0) = listOf(Input(key,true,at),Input(key,false,at+50))
    @Test fun singleImmediate() {
        val e=GestureEngine(); e.bindings=listOf(Binding(1,Fingerprint.of(tap(),Timing())))
        assertNull(e.offer(tap()[0])); assertEquals(1L,e.offer(tap()[1])?.matched)
    }
    @Test fun prefixWaitsForDouble() {
        val e=GestureEngine(); val double=tap()+tap(at=180)
        e.bindings=listOf(Binding(1,Fingerprint.of(tap(),Timing())),Binding(2,Fingerprint.of(double,Timing())))
        tap().forEach { assertNull(e.offer(it)) }; assertNull(e.tick(200))
        assertNull(e.offer(double[2])); assertEquals(2L,e.offer(double[3])?.matched)
    }
    @Test fun prefixTimeoutExecutesSingle() {
        val e=GestureEngine(); val fp=Fingerprint.of(tap(),Timing())
        e.bindings=listOf(Binding(1,fp),Binding(2,"$fp|$fp")); tap().forEach(e::offer)
        assertEquals(1L,e.tick(350)?.matched); assertNull(e.tick(1000))
    }
    @Test fun distinctKeysUseSequenceWindowWhileRepeatedClickUsesClickWindow() {
        val tapA=Fingerprint.of(tap(79),Timing())
        val doubleA=tap(79)+tap(79,180)
        val sequenceAtoB=tap(79)+tap(80,180)
        val e=GestureEngine(Timing(click=300,sequence=700))
        e.bindings=listOf(Binding(1,tapA),Binding(2,Fingerprint.of(doubleA,Timing())),Binding(3,Fingerprint.of(sequenceAtoB,Timing())))
        tap(79).forEach(e::offer)
        assertEquals(300L,e.pendingTimeout())
        assertEquals(250L,e.remainingTimeout(100))
        e.cancel()
        e.bindings=listOf(Binding(1,tapA),Binding(3,Fingerprint.of(sequenceAtoB,Timing())))
        sequenceAtoB.take(2).forEach(e::offer)
        assertEquals(700L,e.pendingTimeout())
    }
    @Test fun timingAndTriple() {
        assertEquals(Fingerprint.of(tap()+tap(at=130)+tap(at=260),Timing()),Fingerprint.of(tap(at=4000)+tap(at=4200)+tap(at=4400),Timing()))
    }
    @Test fun longPressDifferent() {
        assertNotEquals(Fingerprint.of(tap(),Timing()),Fingerprint.of(listOf(Input(79,true,0),Input(79,false,700)),Timing()))
    }
    @Test fun overlapDifferentFromSequential() {
        val overlap=listOf(Input(2,true,0),Input(1,true,30),Input(2,false,80),Input(1,false,100))
        assertNotEquals(Fingerprint.of(overlap,Timing()),Fingerprint.of(tap(2)+tap(1,100),Timing()))
        assertEquals("KEY_2|KEY_1",Fingerprint.of(tap(2)+tap(1,60),Timing()))
    }
    @Test fun quickDistinctPressesAreNotDebounced() {
        assertEquals("TOGGLE|TOGGLE",Fingerprint.of(tap(79)+tap(79,60),Timing()))
    }
    @Test fun duplicatesSuppressed() {
        val e=GestureEngine(); e.recording=true; tap().forEach { e.offer(it); e.offer(it.copy(device=it.device+1)) }
        assertEquals(2,e.duplicates); assertEquals(2,e.tick(1000)?.events?.size)
    }
    @Test fun keyDownAndUpCanArriveThroughDifferentCaptureRoutes() {
        val e=GestureEngine(); e.recording=true
        e.offer(Input(87,true,0,device=1)); e.offer(Input(87,false,40,device=2))
        assertEquals("NEXT",e.finishRecording()?.fingerprint)
    }
    @Test fun incompleteAndCancellation() {
        val e=GestureEngine(); e.offer(Input(1,false,0)); assertFalse(e.pending)
        e.offer(Input(1,true,1)); assertEquals("KEY_1",e.tick(12000)?.fingerprint); assertFalse(e.pending)
        tap().forEach(e::offer); e.cancel(); assertNull(e.tick(900))
    }
    @Test fun mediaPlayAndPauseNormalizeToToggle() {
        assertEquals("TOGGLE",Fingerprint.of(tap(79),Timing()))
        assertEquals(Fingerprint.of(tap(126),Timing()),Fingerprint.of(tap(127),Timing()))
    }
    @Test fun validation() { assertFalse(Fingerprint.valid("garbage")); assertTrue(Fingerprint.valid("K79:D|K79:U")) }
    @Test fun invalidEdgesRejected() {
        assertFalse(Fingerprint.valid("K79:U")); assertFalse(Fingerprint.valid("K79:D"))
        assertFalse(Fingerprint.valid("K79:D|K79:D|K79:U"))
    }
    @Test fun chordOrderWithinToleranceNormalizes() {
        val a=listOf(Input(1,true,0),Input(2,true,30),Input(1,false,100),Input(2,false,110))
        val b=listOf(Input(2,true,0),Input(1,true,40),Input(2,false,100),Input(1,false,130))
        assertEquals(Fingerprint.of(a,Timing()),Fingerprint.of(b,Timing()))
        assertNotEquals(Fingerprint.of(a,Timing()),Fingerprint.of(b.mapIndexed { i,e -> if(i==1) e.copy(time=90) else e },Timing()))
    }
    @Test fun delayedTimerDoesNotMergeSeparateSequences() {
        val e=GestureEngine(); e.recording=true
        tap().forEach { e.process(it) }
        val prior=e.process(Input(79,true,1000))
        assertEquals(1,prior.size); assertEquals(2,prior.single().events.size)
        assertTrue(e.pending)
    }
    @Test fun recordsCommandSequencesAndHolds() {
        assertEquals("NEXT|NEXT",Fingerprint.of(tap(87)+tap(87,200),Timing()))
        val held=listOf(Input(87,true,0),Input(87,false,700))
        assertEquals("HOLD|NEXT",Fingerprint.of(held,Timing()))
    }
    @Test fun oldStoredFingerprintsNormalizeForMatching() {
        assertEquals("TOGGLE",Fingerprint.toSignal("K79:D|K79:U"))
        assertEquals("HOLD|NEXT",Fingerprint.toSignal("M87:D|M87:H"))
        assertTrue(Fingerprint.conflict("K79:D|K79:U","TOGGLE"))
    }
    @Test fun repeatAndMissingKeyUpRecoverWithoutInventingHold() {
        val repeated=GestureEngine(); repeated.recording=true
        repeated.offer(Input(87,true,0)); repeated.offer(Input(87,true,700,repeat=1))
        assertEquals(1,repeated.releaseExpiredHeld(4000))
        assertEquals("HOLD|NEXT",repeated.finishRecording()?.fingerprint)

        val noRepeat=GestureEngine(); noRepeat.recording=true
        noRepeat.offer(Input(87,true,0)); noRepeat.releaseExpiredHeld(4000)
        assertEquals("NEXT",noRepeat.finishRecording()?.fingerprint)
    }
    @Test fun transportRepeatsBecomeOneHeldGesture() {
        val callbacks=TransportCallbackBuffer(holdMs=650)
        assertTrue(callbacks.accept(87,0).isEmpty())
        callbacks.accept(87,180)
        callbacks.accept(87,360)
        callbacks.accept(87,700)
        val events=callbacks.finish(950)
        assertEquals("HOLD|NEXT",Fingerprint.of(events,Timing()))
        val engine=GestureEngine()
        engine.bindings=listOf(Binding(7,"HOLD|NEXT"))
        val result=events.mapNotNull { engine.process(it).lastOrNull() }.lastOrNull()
        assertEquals(7L,result?.matched)
    }
    @Test fun quickTransportCallbacksRemainSeparateTaps() {
        val callbacks=TransportCallbackBuffer(holdMs=650)
        callbacks.accept(87,0)
        callbacks.accept(87,150)
        val events=callbacks.finish(400)
        assertEquals("NEXT|NEXT",Fingerprint.of(events,Timing()))
    }
    @Test fun transportCallbacksWithSlowRepeatCadenceBecomeOneHold() {
        val callbacks=TransportCallbackBuffer(holdMs=650,clickMs=300,quietMs=900)
        callbacks.accept(87,0); callbacks.accept(87,450); callbacks.accept(87,900)
        val events=callbacks.finish(1800)
        assertEquals("HOLD|NEXT",Fingerprint.of(events,Timing()))
    }
    @Test fun callbackBurstsPreserveTripleClicksAndCollapseSlowAmbiguousRepeats() {
        val triple=TransportCallbackBuffer(holdMs=650,clickMs=300,quietMs=900)
        triple.accept(87,0); triple.accept(87,200); triple.accept(87,400)
        val tripleEvents=triple.finish(1300)
        val tripleFingerprint=Fingerprint.of(tripleEvents,Timing())
        assertEquals("NEXT|NEXT|NEXT",tripleFingerprint)
        val engine=GestureEngine().apply { bindings=listOf(Binding(42,tripleFingerprint)) }
        assertEquals(42L,tripleEvents.flatMap(engine::process).single().matched)

        val slow=TransportCallbackBuffer(holdMs=650,clickMs=300,quietMs=900)
        slow.accept(87,0); slow.accept(87,400)
        assertEquals("NEXT",Fingerprint.of(slow.finish(1300),Timing()))
    }
    @Test fun oneBufferedTransportCallbackRemainsATapAfterTheWait() {
        val callback=TransportCallbackBuffer(holdMs=650,clickMs=300,quietMs=900)
        callback.accept(87,1000)
        assertEquals("NEXT",Fingerprint.of(callback.finish(2500),Timing()))
    }
    @Test fun tripleClickWindowTakesPrecedenceOverHoldThreshold() {
        val callback=TransportCallbackBuffer(holdMs=650,clickMs=400,quietMs=900)
        callback.accept(87,0); callback.accept(87,350); callback.accept(87,700)
        assertEquals("NEXT|NEXT|NEXT",Fingerprint.of(callback.finish(1600),Timing(click=400)))
    }
    @Test fun learningRequiresRepeatAndRejectsDuplicates() {
        assertEquals(LearningResult.REPEAT,GestureLearning.evaluate("NEXT",null,emptyList()))
        assertEquals(LearningResult.CONFIRMED,GestureLearning.evaluate("NEXT","NEXT",emptyList()))
        assertEquals(LearningResult.DUPLICATE,GestureLearning.evaluate("TOGGLE","TOGGLE",listOf("K79:D|K79:U")))
    }
}
