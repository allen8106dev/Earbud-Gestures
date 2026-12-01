package com.allen.pulse.engine

/** Platform-independent events. All times are monotonic milliseconds. */
data class Input(val key: Int, val down: Boolean, val time: Long, val device: Int = 0,
                 val repeat: Int = 0, val semantic: Boolean = false,val downTime: Long=0,val eventSource: Int=0)
data class Timing(val click: Long = 650, val hold: Long = 650, val chord: Long = 80,
                  val idle: Long = 450, val sequence: Long = 450) {
    init { require(click in 100..1500 && hold in 200..3000 && chord in 20..250 && idle in 150..3000 && sequence in 150..3000) }
}
data class Binding(val id: Long, val fingerprint: String)
data class Observation(val fingerprint: String, val matched: Long?, val events: List<Input>)

/** Reconstructs press timing when a media-session route only supplies repeated transport callbacks. */
class TransportCallbackBuffer(var holdMs: Long = 650, var clickMs: Long = 650, var quietMs: Long = 900) {
    private var key: Int? = null
    private val times = mutableListOf<Long>()

    fun accept(keyCode: Int, time: Long): List<Input> {
        val completed = if (key != null && (key != keyCode || time - (times.lastOrNull() ?: time) > quietMs)) finish(time) else emptyList()
        if (key == null) key = keyCode
        times.add(time)
        return completed
    }

    fun finish(releasedAt: Long): List<Input> {
        val activeKey = key ?: return emptyList()
        val callbacks = times.toList()
        key = null
        times.clear()
        if (callbacks.isEmpty()) return emptyList()
        val start = callbacks.first()
        val semantic = activeKey in setOf(79, 85, 86, 87, 88, 89, 90, 126, 127)
        val gaps=callbacks.zipWithNext().map { (first,second) -> second-first }
        val span=callbacks.last()-start
        // Preserve a genuine double/triple click even when the configured click
        // interval makes the whole burst longer than the hold threshold. Callback
        // routes have no key-up edges, so longer repeat trains are our hold signal.
        val clickBurst=callbacks.size in 2..3 && gaps.all { it<=clickMs }
        val repeatedHold=callbacks.size>=2 && span>=holdMs && gaps.all { it<=quietMs } && !clickBurst
        if (repeatedHold) {
            return buildList {
                add(Input(activeKey, true, start, semantic = semantic, downTime = start))
                callbacks.drop(1).forEach { time ->
                    add(Input(activeKey, true, time, repeat = if (time - start >= holdMs) 1 else 0,
                        semantic = semantic, downTime = start))
                }
                add(Input(activeKey, false, maxOf(releasedAt, callbacks.last() + 1), semantic = semantic, downTime = start))
            }
        }
        // Callback-only devices do not report press/release edges. A burst slower than
        // the configured click window is ambiguous, so treat it as one press instead
        // of replaying every callback as another track skip.
        if(callbacks.size>1 && gaps.any { it>clickMs }) {
            // Buffering time is not key-down time. Keep the normalized press short so
            // the wait for more callbacks cannot turn an ordinary tap into HOLD.
            val up=start+35
            return listOf(Input(activeKey,true,start,semantic=semantic,downTime=start),
                Input(activeKey,false,up,semantic=semantic,downTime=start))
        }
        return callbacks.mapIndexed { index, time ->
            val up = minOf(time + 35, callbacks.getOrNull(index + 1)?.minus(1) ?: Long.MAX_VALUE)
            listOf(Input(activeKey, true, time, semantic = semantic, downTime = time),
                Input(activeKey, false, maxOf(time, up), semantic = semantic, downTime = time))
        }.flatten()
    }

}

/** Decodes raw key events into command-sequence fingerprints and normalizes held presses. */
object Fingerprint {
    fun of(events: List<Input>, timing: Timing): String {
        val pressed = mutableMapOf<Int, Input>()
        val repeated = mutableSetOf<Int>()
        data class Press(val key: Int,val down: Input,val up: Input,val repeated: Boolean)
        val presses = mutableListOf<Press>()
        events.forEach { event ->
            if(event.repeat>0) {
                if(event.down && event.key in pressed) repeated.add(event.key)
                return@forEach
            }
            if(event.down) pressed[event.key]=event
            else {
                val down=pressed.remove(event.key)?:return@forEach
                presses.add(Press(event.key,down,event,event.key in repeated))
                repeated.remove(event.key)
            }
        }
        val tokens = mutableListOf<String>()
        val ordered=presses.sortedBy { it.down.time }
        var index=0
        while(index<ordered.size) {
            val first=ordered[index]
            var end=index+1
            var latestRelease=first.up.time
            while(end<ordered.size) {
                val candidate=ordered[end]
                if(candidate.down.time-first.down.time>timing.chord || candidate.down.time>latestRelease) break
                latestRelease=maxOf(latestRelease,candidate.up.time)
                end++
            }
            val group=ordered.subList(index,end)
            val normalized=if(group.size>1) group.sortedBy { it.key } else group
            normalized.forEach { press ->
                if(press.repeated || press.up.time-press.down.time>=timing.hold) tokens.add("HOLD")
                tokens.add(commandForKey(press.key))
            }
            index+=group.size
        }
        return tokens.joinToString("|")
    }

    /** Store command sequences such as NEXT|NEXT or HOLD|TOGGLE. */
    fun commandForKey(key: Int): String = when(key) {
        79,85,126,127 -> "TOGGLE" // Headset hook and PLAY/PAUSE are one gesture command.
        87 -> "NEXT"
        88 -> "PREVIOUS"
        90 -> "FAST_FORWARD"
        89 -> "REWIND"
        86 -> "STOP"
        24 -> "VOLUME_UP"
        25 -> "VOLUME_DOWN"
        else -> "KEY_$key"
    }

    fun valid(value: String): Boolean {
        if(value.length !in 1..4096) return false
        val tokens=value.split('|'); if(tokens.size>64) return false
        if(signalValid(tokens)) return true
        if(tokens.size>64) return false
        val held=mutableSetOf<String>()
        for(edge in tokens) {
            if(!edge.matches(Regex("[KM][0-9]{1,4}:[DUH]"))) return false
            val key=edge.substringBefore(':')
            if(edge.endsWith(":D")) { if(!held.add(key)) return false }
            else if(!held.remove(key)) return false
        }
        return held.isEmpty()
    }

    /** Converts fingerprints saved by earlier Pulse versions to the command-sequence format. */
    fun toSignal(value: String): String? {
        if(!valid(value)) return null
        val tokens=value.split('|')
        if(signalValid(tokens)) return tokens.joinToString("|") { token ->
            if(token.startsWith("KEY_")) "KEY_${token.removePrefix("KEY_").toInt()}" else token
        }
        val pressed=mutableMapOf<String,Int>()
        val signal=mutableListOf<String>()
        tokens.forEach { edge ->
            val key=edge.substringBefore(':')
            val code=key.drop(1).toIntOrNull()?:return null
            if(edge.endsWith(":D")) pressed[key]=code
            else {
                val down=pressed.remove(key)?:return null
                if(edge.endsWith(":H")) signal.add("HOLD")
                signal.add(commandForKey(down))
            }
        }
        return signal.takeIf { it.isNotEmpty() }?.joinToString("|")
    }

    fun containsKey(value: String,key: Int): Boolean = toSignal(value)?.split('|')?.contains(commandForKey(key))==true
    fun conflict(a: String, b: String): Boolean = toSignal(a)!=null && toSignal(a)==toSignal(b)

    private fun signalValid(tokens: List<String>): Boolean {
        var holdPending=false
        val command=Regex("(?:NEXT|PREVIOUS|TOGGLE|FAST_FORWARD|REWIND|STOP|VOLUME_UP|VOLUME_DOWN|KEY_[0-9]{1,4})")
        for(token in tokens) {
            if(token=="HOLD") { if(holdPending) return false; holdPending=true }
            else if(command.matches(token)) holdPending=false
            else return false
        }
        return !holdPending
    }
}

class GestureEngine(var timing: Timing = Timing()) {
    private val buffer = mutableListOf<Input>()
    private val held = mutableSetOf<Int>()
    private val pressedAt = mutableMapOf<Int,Long>()
    private val recent = ArrayDeque<Input>()
    var bindings: List<Binding> = emptyList()
    var recording = false
    var duplicates = 0; private set
    val pending: Boolean get() = buffer.isNotEmpty()
    val hasHeld: Boolean get() = held.isNotEmpty()
    val oldestHeldAt: Long? get() = held.mapNotNull { pressedAt[it] }.minOrNull()
    /** Advance on event time as well as scheduled deadlines, so a delayed UI callback cannot merge taps. */
    fun process(event: Input): List<Observation> = buildList {
        tick(event.time)?.let(::add)
        offer(event)?.let(::add)
    }
    fun cancel() { buffer.clear(); held.clear(); pressedAt.clear(); recent.clear() }
    fun offer(event: Input): Observation? {
        if (recent.any { it.key == event.key && it.down == event.down && it.time == event.time && it.repeat == event.repeat }) {
            duplicates++; return null
        }
        recent.addLast(event)
        while (recent.size > 32) recent.removeFirst()
        if(event.repeat>0) {
            if(event.down && event.key in held) {
                buffer.add(event)
                if(buffer.size>64) cancel()
            }
            return null
        }
        if (event.down) {
            if(!held.add(event.key)) return null
            pressedAt[event.key]=event.time
        } else {
            if(!held.remove(event.key)) return null
            pressedAt.remove(event.key)
        }
        buffer.add(event)
        if (buffer.size > 64) { cancel(); return null }
        if (!recording && held.isEmpty()) {
            val fp = Fingerprint.of(buffer, timing)
            val exact = bindings.firstOrNull { it.fingerprint == fp }
            val longer = bindings.any { it.fingerprint.startsWith("$fp|") }
            if (exact != null && !longer) return finish()
        }
        return null
    }
    fun tick(now: Long): Observation? {
        if (!recording) releaseExpiredHeld(now)
        val last = buffer.lastOrNull() ?: return null
        if (held.isNotEmpty()) {
            if (now - last.time > 10_000) cancel()
            return null
        }
        return if (now - last.time >= pendingTimeout()) finish() else null
    }
    fun pendingTimeout(): Long {
        if (recording) return RECORDING_IDLE_MS
        val events = buffer
        if (events.isEmpty()) return timing.sequence
        val fingerprint = Fingerprint.of(events, timing)
        val continuations=bindings.asSequence().map { it.fingerprint }
            .filter { it.startsWith("$fingerprint|") }
            .map { it.removePrefix("$fingerprint|").substringBefore('|') }
            .toList()
        val last=fingerprint.substringAfterLast('|')
        return when {
            continuations.isEmpty() -> timing.sequence
            continuations.any { it==last } -> timing.click
            else -> timing.sequence
        }
    }
    fun remainingTimeout(now: Long): Long {
        oldestHeldAt?.let { return (it + 4000 - now).coerceAtLeast(0) }
        val last=buffer.lastOrNull() ?: return 0
        return (pendingTimeout()-(now-last.time)).coerceAtLeast(0)
    }

    /** A missing key-up is released as a short press unless Android supplied repeat events. */
    fun releaseExpiredHeld(now: Long,afterMs: Long=4000): Int {
        val expired=held.filter { now-(pressedAt[it]?:now)>=afterMs }
        expired.forEach { key -> releaseMissingKeyUp(key) }
        return expired.size
    }

    fun releaseAllHeld() { held.toList().forEach(::releaseMissingKeyUp) }

    fun finishRecording(): Observation? {
        if(!recording) return null
        releaseAllHeld()
        return if(buffer.isEmpty()) null else finish()
    }

    private fun releaseMissingKeyUp(key: Int) {
        val start=pressedAt.remove(key)?:return
        val down=buffer.lastOrNull { it.key==key && it.down && it.repeat==0 }?:Input(key,true,start)
        buffer.add(Input(key,false,start,down.device,semantic=down.semantic,downTime=start,eventSource=down.eventSource))
        held.remove(key)
        if(buffer.size>64) cancel()
    }
    private fun finish(): Observation {
        val events = buffer.toList()
        val fp = Fingerprint.of(events, timing)
        val result = Observation(fp, bindings.firstOrNull { it.fingerprint == fp }?.id, events)
        buffer.clear(); held.clear(); pressedAt.clear()
        return result
    }

    companion object { const val RECORDING_IDLE_MS=900L }
}
