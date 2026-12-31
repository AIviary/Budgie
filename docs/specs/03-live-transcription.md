# 03 — Recording, live transcription and silence trimming

Status: **approved on 2026-12-21, with D1 (b): a held short phrase goes out alone after 5 s of silence.**
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 3. Review findings: [legacy-code-review.md](../legacy-code-review.md) §5.1–§5.6, §5.8, and the §9 notes on the final window and on `takeSegmenter`.

This description is the only source for the new code. It says what the code must do, not how the old code did it.

## Scope

Everything from the microphone to the samples a model decodes: recording, the live parts cut while the user speaks, and the silence trimming of a whole recording. Inherited lines were counted with `scripts/inherited_lines.py` at `36fda0b`.

### Rewritten from this description

1. **`LiveSegmenter.kt`, whole file** (63 inherited lines). That includes `PartPlanner` and `joinParts`, which hold inherited lines too. Their behaviour is kept exactly, and Budgie's existing tests for them stay.
2. **`SilenceTrimmer.kt`, whole file** (55). The class that wrapped one native VAD becomes a stateless `object`: a trim pass over a detector it is given, the range helpers, and the model-file copy.
3. **New `VoiceDetector.kt`**: the voice-detector interface, and `SileroDetector`, which wraps sherpa-onnx's vendored `Vad`. The `Vad` class itself is not changed.
4. **New `VadPool.kt`**: the one VAD kept between dictations, shared by the live path and trimming. It replaces the service's two separate pools (`reuseLiveVad`/`returnLiveVad` with `liveVadLock`, and `silenceTrimmer` with `trimmerLock`/`trimmerBusy`/`trimmerFailed`).
5. **New `LiveCapture.kt`**: the capture buffer and the live-segmenter thread, with no Android types. It replaces the PCM and segmenter half of the service's private `CaptureSession` class. That class is Budgie's code, but §5.1, §5.8 and the §9 `takeSegmenter` note all need it changed, and it has no tests today.
6. **`Audio.kt`**: `pcmToFloats` and `floatsToPcm` (8 inherited lines). Same contracts. A new constant `PAUSE_S` moves here.
7. **`MicLevel`** moves out of `BudgieView.kt` into its own `MicLevel.kt`. `of` is rewritten (7 inherited lines), and Budgie's `loudness` moves unchanged. The plan gives `BudgieView.kt` to PR 5, but `MicLevelTest.kt` to PR 3, and `of` runs on the recorder thread. Moving it here keeps the code and its test in one PR, and PR 5's count drops by 7.
8. **In `WhisperAccessibilityService.kt`** (49 inherited lines):

   | Function | Inherited lines | Note |
   |---|---|---|
   | `startRecording` | 24 | the whole function; the recorder and the reader loop |
   | `transcribeLive` | 7 | 2 of them are its doc comment, which the script files under `worker` |
   | `createLiveSegmenter` | 4 | |
   | `stopAndTranscribe` | 2 | |
   | `cancelRecording` | 2 | 1 is its doc comment, which the script files under `transcribeLive` |
   | `transcribe` | 3 | only the trimming step; it moves into a new `prepareSamples` (below). The rest of `transcribe` stays for PR 9 |
   | `transcribeLocal` | 3 | the script reports 4: the 4th is the doc comment of `whisperTranslates`, which isn't PR 3's |
   | `trimSilence` | 3 | |
   | the `trimmerLock` field | 1 | it goes away with `VadPool` |

   **Note on the script's labels.** It reports 21 lines under `feedPending`. `feedPending` itself has none: those are the service fields declared after the `CaptureSession` class (`handler`, `hideFeedback`, `onRightEdge`, `yFraction`, `cleanupThisDictation`, `translateTo`, the arc fields, `transcriberLock`, `localTranscriber`, `pendingLoads`, `modelLoading`, `trimmerLock`). The script gives every line to the last `fun` it passed. Only `trimmerLock` is PR 3's. The overlay and arc fields belong to PR 5, and the model fields to PR 9.

   Budgie's lines that change with these: `unloadTrimmer`, `reuseLiveVad`, `returnLiveVad`, `hasLoadedNative`, the `TRIM_SILENCE` branch of the prefs listener, `abortRecording`, the Whisper branch of `pickTranslation`, and the capture cleanup in `onDestroy`.
9. **Tests.** The inherited lines of `LiveSegmenterTest` (19), `SilenceTrimmerTest` (9) and `MicLevelTest` (2) are replaced by new tests written from this description. Budgie's own tests in those files (`startAfter`, `silenceToDrop`, the `SILENCE_KEEP_S` margin, padding after dropped silence, the join rules, `copyAsset`, `loudness`) stay as they are. `AudioTest`, `LiveFeedPumpTest` and `WhisperChunksTest` are unchanged.
10. **Call sites in `LocalTranscriberIntegrationTest`** (PR 4's file): the live-segmenter and trimmer cases are moved to the new API, and three VAD cases are added (see Tests).

The PR is done when the script reports zero for items 1–9.

### Kept as they are

- `LiveFeedPump` (the wakeup between the recorder and the segmenter thread) and its tests.
- `Audio.normalize`, `Audio.normalizePcm`, `Audio.HighPass`, `Audio.samples`, `PAD_S`, `GAP_S`.
- `WhisperChunks` and how `LocalTranscriber` uses `LiveSegmenter.joinParts`.
- `Dictation`, `RetryPayload`, `enter`, `setPending`, `advanceSession`, `isSessionActive`, `submitModelTask`, `pinnedDecode`, `releaseRecorder`, `joinReader`, `worker`, `fail`, `finish`, `handleTranscriptionResult`, `retry`, and the rest of `transcribe` (routing to the cloud, Whisper translation or the local model). Their calls into this area change only where named here.

## Behaviour

What the user sees doesn't change, except where D1 applies. A dictation is recorded, cut into parts while the user speaks (local models), or trimmed after the stop, and the text comes out as today.

### Recording (`startRecording`, main thread)

1. **Microphone permission** missing: "Allow the microphone in the Budgie app" (3 s), nothing else happens.
2. **The read size** is `AudioRecord.getMinBufferSize(16000, mono, PCM16)`. If that is not positive: "Microphone not available" (3 s).
3. **The recorder** is created with:
   - source `VOICE_RECOGNITION` (meant for speech recognition, without call processing), or `MIC` when the `mic_source` pref is `mic`;
   - 16 kHz, mono, PCM16;
   - a buffer of the larger of twice the read size and `RECORDER_BUFFER_BYTES` (32,000, one second). Reads stay small for level updates and live parts, but the recorder holds a second, so a reader that is briefly held up loses nothing.

   Failures:
   - `SecurityException` at creation: "Microphone not allowed".
   - `IllegalArgumentException` at creation: "Microphone not available".
   - Not initialized, `startRecording` throws `IllegalStateException`, or it isn't recording afterwards: the recorder is released, and "Microphone is busy" is shown. That's another app or a call holding the microphone.

   All of these show for 3 s, and every early return releases a recorder it created.
4. **Then, in this order:**
   - the capture session is created and becomes the current one;
   - this dictation's cleanup flag is set from the caller, and its target language is cleared;
   - the target field is captured (`captureTarget()`);
   - a new session ID is taken (`advanceSession()`);
   - the state enters `Recording`;
   - the button vibrates: the cleanup pattern when the hold started a cleanup recording, else a click.
5. **Recording limit.** The limit and the warning 30 s before are always scheduled (`recordingLimitMs`, `recordingWarningMs`): `max_recording_minutes`, at most an eighth of the heap as PCM, or that ceiling alone when the pref is 0. `enter` removes both when the state leaves `Recording`.
6. **The local model.** In local mode, `ensureModelLoaded()` runs, so a model released for inactivity loads while the user speaks.
7. **High-pass.** With `clean_audio`, one `Audio.HighPass` is made for this recording.
8. **The reader thread starts.** With `wantsLiveSegmenter()` (local mode, `trim_silence` and `live_transcription` all on), so does the live feed (below).
9. **If a thread can't be started** (out of memory):
   - the capture session is dropped and live feeding is cancelled;
   - the recorder is stopped, and released here if the reader never started;
   - the state goes back to `Idle` for this session;
   - "Microphone not available" is shown.

   It never crashes.

### The reader thread (`Budgie:recorder`)

- It runs at `THREAD_PRIORITY_URGENT_AUDIO`, and loops while the capture session is active.
- **Each read**, into one buffer of the read size made at start:
  1. Only whole 16-bit samples go on (§5.8). Each read asks for the whole buffer, an even size, and `AudioRecord` copies whole frames, so a read never ends mid-sample. A single `and 1.inv()` on the byte count keeps a half sample out of the filter, the level and the buffer anyway; it does not realign later samples, which a read ending mid-sample would shift (round-2 review wording). (Deep review: this replaces `SampleAligner`, which carried a stray byte to the next read).
  2. The high-pass filter runs over them, in place.
  3. They are appended to the capture buffer (`LiveCapture.append`). That call returns at once: it never waits for the segmenter or the VAD.
  4. **The level**, at most every 50 ms (`LEVEL_UPDATE_MS`): `MicLevel.of` over the same bytes is stored as the latest level. If no level update is already posted, one is posted to the main thread. It reads the latest level when it runs, and only for the active session it updates the budgie and the edge glows. So at most one update is ever waiting.
- **A negative read** (an error) is logged and ends the loop.
- **Empty reads.** Zero bytes: sleep 10 ms (`EMPTY_READ_WAIT_MS`). After 100 in a row (`MAX_EMPTY_READS`, about a second), log and end the loop, so a recorder that returns nothing can't spin at audio priority.
- **Any `Throwable`** is logged, and ends the loop.
- **In `finally`:**
  - the reader releases the recorder itself, so the recorder is never freed while it is being read;
  - if the session is still active (the loop ended by itself: the microphone was taken away), it posts to the main thread: if this is still the current capture session and the state is `Recording`, stop and transcribe what was captured.

### Live transcription while recording (local mode)

The idea, as today: Silero VAD watches the recording. After a pause, once the speech since the last part spans at least 3 s (pauses included), that part is decoded on the model thread while the user keeps talking. After the stop only the last part is left, so the wait no longer grows with the length of the dictation.

**The live feed (`LiveCapture`, thread `Budgie:segmenter`).**
1. The thread first creates the segmenter (`createLiveSegmenter`, below). Loading the VAD takes a moment. The reader records meanwhile, and the segmenter catches up afterwards.
   - If no segmenter can be made, the thread ends. The reader stops offering wakeups, so no thread is woken per buffer for nothing.
2. Then it loops on `LiveFeedPump.awaitDrain()`. Each drain feeds every stored sample the segmenter hasn't been given, in order, each exactly once:
   - in slices of at most `sliceSamples` (1 s);
   - converted with `Audio.pcmToFloats` (with an offset) into one float buffer made once per capture;
   - converted outside the buffer's lock: stored bytes are never rewritten, and growth copies into a new array, so a slice read outside the lock stays valid.
3. Between slices it checks for a cancel.
4. **When the pump is closed for a stop** (`takeSegmenter`), the thread makes one last drain. Every stored sample is then fed. It hands the segmenter over and ends.
5. **Errors (§5.1).** Any `Throwable` on this thread (from creating the segmenter, a feed, an out-of-memory) is caught and logged. The segmenter is cancelled, which gives the VAD back, and the thread ends. The recording goes on. At the stop there is no segmenter, so the whole recording takes the normal path.
6. **Exactly one owner.** Whatever happens, the segmenter ends up owned by exactly one party: the thread, the caller of `takeSegmenter`, or nobody once cancelled. That owner either finishes it or cancels it, never both and never neither.

**`createLiveSegmenter(sessionId)`** runs on the segmenter thread. It returns null when:
- the session is no longer active;
- no local model is installed;
- the capture no longer wants a segmenter (deep review): `startLive` hands `create` a `stillWanted` check, false once `takeSegmenter` gave up or `cancelLive` ran. It is checked right before `VadPool.checkout()`, so a thread the stop gave up on doesn't load or hold the kept VAD while trimming needs it;
- the pool has no detector (`VadPool.checkout()` is null: the load failed before, or the service is being destroyed).

Otherwise it builds the `LiveSegmenter` with:
- the detector;
- `onClosed`, which gives the detector back to the pool;
- the part decoder (below).

If building it throws, the detector goes back to the pool before the exception is logged (§5.1).

**The part decoder** gets a part (`FloatArray`), and returns a `Future<String?>` at once, without blocking:
- The work goes to `modelExecutor` through `submitModelTask`, so it queues behind a model load like a whole recording does. If `submitModelTask` refuses (destroyed), the future completes with null.
- When it runs on the model thread:
  - If the future was cancelled, or the session is no longer active (cancelled, discarded, a hold stopped waiting, destroyed), it completes with null without decoding.
  - Else, with `clean_audio` (read when the segmenter was made), `Audio.normalize` brings this part to its own level, as a whole recording would get.
  - Then it decodes inside `pinnedDecode`, under `transcriberLock`, with the loaded model. No model loaded completes the future with null.
  - Any `Throwable` completes it exceptionally. It never escapes the task.

**`LiveSegmenter`** (see the interface below):
1. **Feeding.**
   - It copies the samples into its own buffer. The caller's array is reused.
   - It gives the detector whole windows only (`windowSize`, 512). The rest waits for the next feed.
   - Then it collects the finished speech segments from the detector and hands each to the `PartPlanner`.
2. **Parts.** When the planner returns a group of segments, that group becomes a part:
   - the segments are widened by `PAD_S` (0.3 s) on each side, clamped to the audio received so far, and merged where they touch or overlap (`speechRanges`);
   - anything up to the last sample an earlier part used is cut off (`startAfter`), so no audio goes into two parts;
   - what is left is joined with `GAP_S` (0.2 s) of silence between ranges (`joinRanges`) and handed to the decoder.
3. **Letting go of audio.**
   - After a part, every sample up to the end of that part is dropped, except what the detector hasn't been given yet.
   - While the detector is outside speech and the planner holds nothing, all but the newest `SILENCE_KEEP_S` (2 s) is dropped, once twice that much is held (`silenceToDrop`).
   - What is dropped counts as used, so a later part's padding stops at it.
   - Sample positions stay absolute (counted from the start of the recording), whatever was dropped.
4. **A short phrase followed by a long pause (§5.2, D1).** While the planner holds a phrase that is still shorter than 3 s, nothing used to be dropped, for as long as the silence lasted.
   - New rule: when the detector has been given `LONE_PHRASE_PAUSE_S` of audio after the held phrase's last sample, and it isn't in speech now, the held phrase goes out as a part on its own. Dropping then resumes.
   - If speech starts before that, the phrase waits for it and goes out with it, as today.
5. **A part that fails (§5.3).** Failed means: its future completed exceptionally, was cancelled, or gave null.
   - On every feed, the futures submitted so far are checked without blocking (from the oldest one not yet known to have finished).
   - At the first failure: the failure is logged (the part's number, and the cause's class and message, never audio or text), the parts still queued are cancelled, no further part is submitted, and the segmenter closes. That frees its buffer and gives the detector back to the pool at once.
   - Later feeds do nothing. `finish` returns `Failed`.
6. **`finish()`**, called once on the transcribe worker after the stop:
   - It flushes the detector, collects the last segments and submits what the planner still holds.
   - It does **not** feed the last incomplete window. The native VAD never classifies fewer than 512 samples, not even on flush (§5.6). Since sherpa-onnx v2.0.2, `Flush` in `voice-activity-detector.cc` adds the samples left over in `last_` to a segment that is still open, without classifying them (v1.13.8 ignored them). Budgie feeds whole windows only, so nothing is left over. The padding of the last segment already reaches the end of the audio, so those samples are not lost.
   - It closes in a `finally`, so the detector goes back even if flushing throws (§5.1). Then it waits for the parts in order, outside its lock.
   - Results:
     - no part at all: `NoSpeech`;
     - every part gave text: `Text(joinParts(texts), parts)`;
     - a part failed, or anything threw: the failure is logged as in 5, the parts after it are cancelled, and the result is `Failed`.

     An interrupt while waiting also gives `Failed`, with the interrupt flag set again.
   - `finish` never throws. Called a second time, or after a cancel, it returns `Failed`.
7. **`cancel()`** closes and cancels every part not yet started. It is idempotent.
8. **Closing** happens once, whichever way it comes: the buffer is freed, the detector is reset, and `onClosed` runs. `onClosed` runs even if the reset throws, and an exception from `onClosed` is logged, not thrown.

**`transcribeLive`** (transcribe worker):
- It notes the part count, calls `finish()`, and acts on the result:
  - `Text`: log "Live transcription: N part(s), M while recording, X ms after stop", then `handleTranscriptionResult(text)`.
  - `NoSpeech`: `fail(pcm, "No speech detected")`. The recording is kept for a retry.
  - `Failed`: if the session is still active, log it and transcribe the whole recording through the normal path with trimming (`transcribe(pcm, trim = true)`). That path reports any error. By then the segmenter has given the detector back, so trimming reuses the same one.
- Live transcription is skipped for an offline Whisper translation, and retries always use the normal path.

### Stop, cancel and abort

- **`stopAndTranscribe`** (main thread):
  - enters `Transcribing` for the active session, stops the recorder (`releaseRecorder`), vibrates, and starts a `Budgie:transcribe` worker;
  - if that thread can't be started, live feeding is cancelled and the dictation ends with "Something went wrong" instead of a crash.

  On the worker, in this order:
  1. Join the reader (at most 1 s), then snapshot the audio.
  2. If there is audio, store it as the retry payload (`setPending`) **before** waiting for the segmenter, so a hold meanwhile stops with the recording.
  3. Take the segmenter (`takeSegmenter`, at most `SEGMENTER_JOIN_MS`, 2 s), then free the capture buffer (`drop`), so a long recording isn't held twice while it is transcribed.
  4. No audio: cancel any segmenter, and finish with "No audio captured".
  5. A segmenter, and no offline Whisper translation (`whisperTranslates()`): `transcribeLive`.
  6. Otherwise, cancel any segmenter, and `transcribe(pcm, trim = trim_silence)`.

  Any `Throwable` on the worker ends in `fail` with the recording if one was captured, as today.
- **`takeSegmenter`** really returns within `SEGMENTER_JOIN_MS` (the §9 note):
  - it closes the pump and waits for the segmenter thread, holding no lock that the thread may hold;
  - if the thread ended, it returns the segmenter, with every stored sample fed (or null if none was made or it failed);
  - if not, it returns null and gives up the segmenter, which the thread cancels when it gets to it. The recording then takes the normal path.
- **`cancelLive`** doesn't wait for the segmenter thread, so it is called straight from the main thread (a cancel that closes a handed-over segmenter may take the VAD pool's lock, which a VAD load holds; the main thread only calls `cancelLive` before any handover, so it never waits there):
  - it marks the live feed cancelled and closes the pump;
  - the segmenter thread cancels its segmenter at the next check;
  - a segmenter already handed over is cancelled at once.
- **Where cancels happen:**
  - **`abortRecording`** (a screen-off cancel, or settings opened from the arc) stops the recorder and calls `cancelLive`. The `Budgie:abort` thread is no longer needed.
  - **Picking an offline Whisper translation** on the arc calls `cancelLive`. The `Budgie:cancel-live` thread is no longer needed. Whisper translates the whole recording after the stop.
  - **`onDestroy`** calls `cancelLive` on the main thread, then on the model thread unloads the model and closes the pool (`VadPool.close`).

### Silence trimming (the normal path)

- **`prepareSamples(pcm, trim, normalize): FloatArray?`** (new, transcribe worker; called by `transcribe`, which PR 9 rewrites):
  1. Without `trim`, `Audio.pcmToFloats(pcm)`.
  2. With `trim`, `trimSilence(pcm)`, which trims from the recorded bytes, so the whole recording is never held as floats too:
     - null means no speech: `prepareSamples` returns null, and `transcribe` fails with "No speech detected" and keeps the recording for a retry;
     - otherwise log "Trimmed silence: Xs -> Ys".
  3. With `normalize`, `Audio.normalize`, after trimming, so the level is measured on the speech that is sent. Log the gain.
- **`trimSilence(pcm)`:**
  - It checks a detector out of the pool.
  - If there is none (the load failed, or destroyed), the recording is used untrimmed and `Audio.pcmToFloats(pcm)` is returned.
  - Otherwise `SilenceTrimmer.trim(detector, pcm)`, with the detector given back in a `finally`.
  - An exception from the pass is logged, and the recording is used untrimmed (`Audio.pcmToFloats(pcm)`). Today it ended the dictation with "Something went wrong".
- **`SilenceTrimmer.trim(detector, pcm)`** (and the same for a `FloatArray` of samples):
  - It resets the detector and feeds it every whole window of the recording (the last incomplete window is not fed, as above). From PCM, only one window at a time and the kept speech become floats (`Audio.pcmSample`).
  - It flushes and collects the segments.
  - It widens them by `PAD_S`, clamps them to the recording (`speechRanges`), and joins them with `GAP_S` (`joinRanges`).
  - No segment: null.
- **On retry, nothing is trimmed:** if the VAD found no speech, the user wants the raw audio tried. This is unchanged and lives in `retry`.

### The voice detector and the pool

- **One VAD configuration (§5.4).** Trimming used a 0.5 s pause, live used 0.6 s, and only 0.6 s was explained. Both now use `Audio.PAUSE_S` = 0.6 s, a little longer than the pause between words.
  - For trimming this makes no audible difference. Pauses up to about 0.6 s were already kept whole, because the 0.3 s padding on both sides merges the ranges around them.
  - Silero settings (`SileroDetector.load`):
    - threshold 0.4, a little more sensitive than the default, so quiet words aren't cut;
    - minimum speech 0.1 s;
    - window 512;
    - maximum speech 30 s (after 30 s of speech the native VAD gets stricter, so shorter pauses end the segment);
    - 16 kHz, 1 thread.
- **`SileroDetector.load(modelFile)`:**
  - null without a model file;
  - null, with a log line, if anything throws, an `Error` included;
  - it copies each window into its own reused 512-sample array, because the native call reads the whole array it is given;
  - `poll` turns the native front segment into `start..start + size - 1` and pops it;
  - `release` frees the native object once, and later calls do nothing.
- **The model file (`SilenceTrimmer.modelFile`):**
  - It is the bundled `silero_vad.onnx`, copied once to `files/vad/silero_vad-<lastUpdateTime>.onnx`, so an update brings its own copy.
  - The copy is written to a `.tmp` file and renamed. Other files in the folder are deleted.
  - The path is cached after the first copy.
  - It is null if the copy fails. `copyAsset` keeps its contract and its tests.
- **`VadPool`.** One kept detector, loaded on first use, shared by the live path and trimming:
  - **`checkout()`:**
    - The kept detector if it is free, reset.
    - If it is in use, a second, temporary one is loaded, so a native object is never used by two threads. That happens when a new recording starts while an old dictation is still trimming.
    - If the reset throws, that detector is released and a fresh one is loaded.
    - Null when closed, or when a load failed before (§5.5).
  - **`giveBack(d)`:** the kept one becomes free again, or is released if a release was asked for meanwhile or the pool is closed. A temporary one is released. A detector given back twice, or one the pool doesn't know, is ignored.
  - **`release()`** (idle release, screen off, memory pressure, on the model thread): frees the kept detector now, or when it comes back.
  - **`close()`** (destroy): like `release`, and later checkouts return null.
  - **A failed load (§5.5)** (null, or a `Throwable`) is remembered. Checkouts return null without trying again until `retryLoad()`, which the service calls when `trim_silence` changes, as `trimmerFailed` was reset before. Today a failed live load was retried, under a lock, on every dictation.
  - **`loaded`** and `retryLoad()` never block: the main thread uses them (`hasLoadedNative`, the prefs listener).
  - Trimming no longer waits for another trim. A second trim at the same time gets a temporary detector.

### Audio conversions and the level

- **`Audio.pcmToFloats(pcm, length = pcm.size, dest = null, offset = 0)`:**
  - It converts `length / 2` little-endian signed 16-bit samples from `pcm[offset]` on, each divided by 32768, so the range is [-1, 1).
  - An odd last byte is ignored.
  - `dest` is used when it holds at least that many samples, and may then be longer than the result. Otherwise a new array of exactly that size is returned.
- **`Audio.floatsToPcm(samples)`:**
  - Each sample times 32768, cut toward zero (Kotlin `toInt`), clamped to [-32768, 32767], little-endian.
  - Round-tripping `pcmToFloats` output gives the same bytes. The rounding rule matches today's, so uploads stay byte-identical.
- **`MicLevel.of(pcm, count)`:**
  - The RMS of the `count / 2` whole samples (little-endian signed 16-bit), divided by 32768, times 8.5, clamped to [0, 1].
  - Fewer than one whole sample gives 0.
  - `loudness` is unchanged.

### Threads and locks

| Work | Thread | Locks taken |
|---|---|---|
| `startRecording`, `stopAndTranscribe`, `abortRecording`, `cancelLive`, `pickTranslation`, the prefs listener (`retryLoad`), `hasLoadedNative` (`loaded`) | main | none of this area's (atomics only) |
| read, align, filter, append, level | `Budgie:recorder` | the capture buffer's lock, briefly, to copy bytes in |
| create the segmenter (pool checkout, may load), convert, feed, submit parts, close on error | `Budgie:segmenter` | the buffer lock briefly per slice (never while converting or feeding), the segmenter's lock during a feed, then the pool's lock through `onClosed` |
| join the reader, snapshot, take, drop, `finish` (waits for parts), `prepareSamples`, `trimSilence` | `Budgie:transcribe` | the buffer lock briefly, the segmenter's lock (never while waiting for a part), the pool's lock for checkout and give-back |
| part decodes, `transcribeLocal`, `VadPool.release`/`close`, model unload | `Budgie:model` (`modelExecutor`, through `submitModelTask`) | `transcriberLock`, the pool's lock |

Rules:
- **The reader never waits on the VAD or the segmenter.** It takes only the buffer lock, which nobody holds while converting, feeding or decoding.
- **Lock order:** segmenter lock, then pool lock, then native calls. `transcriberLock` is only taken on the model thread, never while holding the segmenter's lock or the pool's lock.
- **No lock is held while waiting** for a part, a thread join or a model load.
- **The pool's lock may be held during a load** (about a tenth of a second), so two loads never race. Only background threads take it.
- **Session checks.** Every part, `transcribeLocal` and every result checks `isSessionActive(sessionId)` before acting. A dictation that was cancelled, discarded or stopped never decodes or delivers anything more.
- **No exception escapes** the recorder, segmenter, transcribe or model threads.

### Logging

Only counts, durations, sizes, gains and exception classes and messages are logged. No audio, and no transcript text.

## What changes (by review §)

- **§5.1, the segmenter thread can crash the process, and the VAD can stay checked out.**
  - Everything on the segmenter thread runs inside one catch of `Throwable`, which cancels the segmenter.
  - `finish` closes in a `finally`.
  - A segmenter that fails to build gives its detector back.
  - The single-owner rule means a segmenter that nobody takes is still cancelled.
- **§5.2, silence kept forever after a short phrase.** The held phrase goes out alone after `LONE_PHRASE_PAUSE_S` of silence (D1). The segmenter's memory then stays bounded however long the silence lasts.
- **§5.3, failed parts.**
  - Each failure is logged with its cause.
  - A failure is noticed during the recording, not only at `finish`.
  - After a failure, no part is submitted, the queued ones are cancelled, and the detector goes back at once.
- **§5.4, one pause length.** `Audio.PAUSE_S` (0.6 s) for both paths. That means one VAD configuration, and so one kept VAD instead of two.
- **§5.5, a failed load is retried every dictation.** The pool remembers a failure for both paths until "Trim silence" is switched.
- **§5.6, the final window.** It is no longer fed. The comments and CLAUDE.md say what the native code really does.
- **§5.8, odd byte counts.**
  - `AudioRecord` copies whole frames, so a read of an even size never returns an odd count. The reader masks the count to whole samples anyway, so the filter and the buffer never get a half sample; this guard does not realign the samples after an odd read (deep review: no `SampleAligner`).
  - The live feed advances only by whole samples.
  - The snapshot has an even length.
- **§9, `takeSegmenter` can wait past 2 s.** It now takes no lock before or during the timed join.

Smaller changes:
- `cancelLive` doesn't block, so the `Budgie:abort` and `Budgie:cancel-live` threads go away.
- A trim pass that throws leaves the recording untrimmed instead of failing the dictation.
- A worker thread that can't start ends the dictation with a message instead of crashing.

## Decision (made)

Decided on 2026-12-21: **(b)**, `LONE_PHRASE_PAUSE_S = 5f`.

**D1. When a short phrase held for more speech goes out on its own (§5.2).**

A phrase shorter than 3 s waits for more speech, so that short phrases aren't decoded without context. Today it waits forever, and all the silence after it is kept: 64 KB per second, about 38 MB in 10 minutes, and without limit with the recording limit off.

- **(a) After 2 s of silence (`SILENCE_KEEP_S`), as the review suggests.**
  - Memory after the phrase stays at about 5 s of audio.
  - But any pause of 2–5 s after a short phrase, common while thinking mid-sentence ("I think… we should go"), now splits the sentence into two parts. Each is decoded without the other, and the join rules have to fix the capital.
- **(b) After 5 s of silence (recommended).**
  - Pauses under 5 s behave exactly as today, so ordinary dictation keeps its part boundaries and its accuracy.
  - Memory after a short phrase is capped at about 10 s of audio (about 0.6 MB).
  - Past 5 s the user has usually moved on, and the phrase is decoded during the pause, so the wait after the stop is no longer.

Either way, a phrase followed by speech within the limit is handled as today, and long silence without a held phrase is dropped as today.

## Lessons kept (decisions made since the fork, with their reasons)

- **The reader never waits on the VAD** (1.10.0, commits `c654faa`, `94fe5b6`). It stores PCM and offers a wakeup, and one segmenter thread does the VAD work. The first moments of a recording are never at risk while the VAD loads (1.6.0).
- **A second of recorder buffer, small reads, urgent audio priority.** A busy CPU or a catching-up segmenter loses nothing.
- **The reader releases the recorder** in its own `finally`. Freeing it while it was being read could crash the service (1.4.6).
- **The microphone taken away** mid-recording (a call): what was captured is transcribed (1.6.0).
- **No spinning:** 100 empty reads end the recording, with 10 ms waits between them (`22eb434`).
- **Level updates:** the latest level only, at most one post waiting, every 50 ms at most (`94fe5b6`).
- **High-pass while recording**, one filter per recording, so the VAD, live parts, uploads and retries all get the same audio.
- **The capture buffer** starts sized for 60 s. It grows by copying into a new array, and stored bytes are never rewritten, so conversion can run outside the lock.
- **Every sample fed once, in order.** The segmenter is created on its own thread and catches up on the audio recorded meanwhile.
- **No wakeups without a segmenter** (`4748528`).
- **The retry payload is stored before waiting for the segmenter**, and **the capture buffer is freed** once it is copied and the segmenter is taken (`4748528`).
- **A 2 s limit on waiting for the segmenter** at the stop. After it, the normal path.
- **VAD reuse.** One VAD stays loaded between dictations and is reset before each use. A second, temporary one is made when the first is busy (1.10.0, `3196957`). It is freed with the model on idle release, screen off and memory pressure.
- **Silero settings:** threshold 0.4 (quiet words), minimum speech 0.1 s, maximum speech 30 s, window 512.
- **The VAD model file** is named after the install time (an update brings its own copy), written to a temporary file and renamed, cached after the first copy. A failed copy means no trimming, never a failed dictation (`cf06945`).
- **`PartPlanner`:** a part's speech must span at least 3 s, pauses included, so short phrases get context.
- **`startAfter`:** no audio goes into two parts. A part's padding reaches into the pause before it, and after 30 s of speech the VAD ends segments at shorter pauses. Before this, words repeated at joins (`cf06945`).
- **`SILENCE_KEEP_S` = 2 s.** A later segment's start, less its padding, can reach about 7,935 samples (half a second) back. Two seconds leave a wide margin. Nothing is dropped until twice that is held, so the kept audio isn't moved for every chunk (`4c7db08`).
- **Parts are cut to their speech**, padded 0.3 s, joined with 0.2 s gaps, each normalized on its own.
- **Parts of a cancelled or discarded dictation are skipped** when their turn comes.
- **A failed live path falls back** to the whole recording, trimmed. Live is skipped for offline Whisper translation, and retries use the normal path.
- **Join rules** (`joinParts`, also used for Whisper's 7 s pieces):
  - each text is trimmed, and empty ones are dropped;
  - after a sentence end (`. ? ! … 。 ？ ！`), a lower-case first letter is capitalized;
  - otherwise a leading word with a capital first letter and no other capitals, that isn't "I", is lowered only if the same word appears in lower case somewhere in the dictation. Names, "I", acronyms and German nouns keep theirs;
  - a space goes between parts, except between two characters of the Han, Hiragana or Katakana scripts, or of the CJK Symbols and Punctuation or Halfwidth and Fullwidth Forms blocks. Korean and a switch to Latin script keep the space.
- **No speech means nothing is transcribed**, with the recording kept for a retry, and **a retry is never trimmed**.
- **Normalize after trimming**, so the level is measured on the speech that is sent.
- **Local mode never falls back to the cloud.**

## Performance

This is the area where it matters most: it runs for every buffer of every recording.

- **Flat memory.** The segmenter holds only what a part may still need:
  - the newest 2–4 s while nobody speaks;
  - a held short phrase plus at most `LONE_PHRASE_PAUSE_S` of silence (D1);
  - or the current stretch of speech, which the VAD ends by 30 s.

  Today a short phrase followed by silence makes this grow by 64 KB per second without limit (§5.2). The capture buffer still holds the whole recording, because the retry needs it.
- **The VAD stays loaded between dictations**, and there is now one VAD instead of two (§5.4). It loads once, on first use, on a background thread.
- **A failed load is not retried each time** (§5.5), so a broken install doesn't spend a load attempt, under a lock, on every dictation.
- **No decodes after a failed part** (§5.3). The failure is seen during the recording, the queued parts are cancelled, and no new ones go out, instead of decoding them all before the whole recording is decoded again.
- **No float buffers per chunk.** The live feed converts into one slice-sized buffer made once per capture. The detector gets windows from one reused 512-sample array. The final partial window, which cost an extra array, is gone. The segmenter's own buffer grows by doubling and is reused.
  - What is still allocated is needed: a part's samples, handed to the model thread; one array per speech segment, which the native API returns; and the trimmed output.
- **The reader never waits**, and no main-thread work is added: `cancelLive` and the pool's `loaded` and `retryLoad` are lock-free.
- **Slices of at most 1 s** keep a large backlog (after the VAD loads) from holding the segmenter's lock for long. That is what lets `takeSegmenter` keep its 2 s promise.

## Interface for the tests

These have no Android types (except `SilenceTrimmer.modelFile`, which the tests don't call), so JVM tests cover them. `android.util.Log` is a no-op in the tests. Names are a proposal; the implementation agent may refine them, but the tests must keep passing. All are `internal` in `io.github.oorgalorg.budgie` unless noted. Existing names that tests and other code call are kept.

**`VoiceDetector`** (`VoiceDetector.kt`):
```kotlin
internal interface VoiceDetector {
    /** Samples per window: 512 for Silero at 16 kHz. */
    val windowSize: Int
    /** Classify samples[offset until offset + windowSize]. Positions count samples accepted since the last reset. */
    fun acceptWindow(samples: FloatArray, offset: Int)
    /** True from the start of a speech segment until the pause that ends it has passed. */
    fun inSpeech(): Boolean
    /** End an open segment at the last accepted window, so poll() returns it. */
    fun flush()
    /** The oldest finished segment as first..last sample positions, removed; null when none. Never empty. */
    fun poll(): IntRange?
    /** Forget all state and segments; positions start at 0 again. */
    fun reset()
    /** Free native resources. Later calls to release do nothing; other calls are not allowed. */
    fun release()
}
```
- **`SileroDetector : VoiceDetector`**, with `companion fun load(modelFile: java.io.File?): SileroDetector?`. Only the integration test touches it: loading it loads the native library.

**`VadPool(load: () -> VoiceDetector?)`** (`VadPool.kt`):
- `checkout(): VoiceDetector?`;
- `giveBack(detector: VoiceDetector)`;
- `release()`;
- `close()`;
- `retryLoad()`;
- `val loaded: Boolean`.

**`SilenceTrimmer`** (an `object`; the old class and its `create`/`createVad` go away):
- `const val WINDOW = 512`;
- `trim(detector: VoiceDetector, samples: FloatArray): FloatArray?` and `trim(detector: VoiceDetector, pcm: ByteArray): FloatArray?`, with the same result for the same audio;
- `speechRanges(segments: List<IntRange>, total: Int, pad: Int): List<IntRange>`: each non-empty segment widened by `pad`, clamped to `0..total-1`, sorted, and merged where a range starts at or before the previous end + 1;
- `joinRanges(samples: FloatArray, ranges: List<IntRange>, gap: Int): FloatArray`: the ranges in order, with `gap` zero samples between them;
- `modelFile(ctx: Context): File?`;
- `copyAsset(dir: File, name: String, open: () -> InputStream): File`.

**`LiveSink`** (`LiveCapture.kt`): `fun feed(samples: FloatArray, length: Int = samples.size)` and `fun cancel()`. `LiveSegmenter` implements it. (Tests prep: the default moved here from `LiveSegmenter.feed`, because Kotlin doesn't allow a default value on an overriding function.)

**`LiveSegmenter(detector: VoiceDetector, onClosed: () -> Unit = {}, decode: (FloatArray) -> Future<String?>) : LiveSink`:**
- `feed(samples: FloatArray, length: Int = samples.size)`;
- `finish(): Result`;
- `cancel()`;
- `val partCount: Int`;
- `val heldSamples: Int`, new: how many samples its buffer holds now, for the memory tests;
- `sealed interface Result { data class Text(val text: String, val parts: Int); data object NoSpeech; data object Failed }` (tests prep: an interface and data objects, so the declaration lines aren't the old ones; the tests use them the same way);
- `class PartPlanner(minSamples: Int)`:
  - `add(segment: IntRange): List<IntRange>?` returns the pending segments once the span from the first one's start to the last one's end is at least `minSamples`. An empty segment returns null and is not added;
  - `rest(): List<IntRange>?`;
  - `val isEmpty: Boolean`;
  - new: `val pendingEnd: Int?`, the last sample of the newest pending segment;
- companion:
  - `MIN_PART_S = 3f`, `SILENCE_KEEP_S = 2f`, and new `LONE_PHRASE_PAUSE_S` (5f, D1 (b));
  - `silenceToDrop(held: Int, keep: Int = Audio.samples(SILENCE_KEEP_S)): Int`: `held - keep` once `held >= 2 * keep`, else 0;
  - `startAfter(ranges: List<IntRange>, end: Int): List<IntRange>`: ranges ending at or before `end` are dropped, the others start no earlier than `end + 1`;
  - `joinParts(texts: List<String>): String`.

**`LiveCapture<S : LiveSink>(initialBytes: Int = Audio.SAMPLE_RATE * 2 * 60, joinTimeoutMs: Long = 2000, sliceSamples: Int = Audio.SAMPLE_RATE)`:**
- `append(buf: ByteArray, count: Int)`: `count` is whole samples, as the reader hands them on (deep review); feeding consumes whole samples only;
- `startLive(create: (stillWanted: () -> Boolean) -> S?)`: starts thread `Budgie:segmenter`; `stillWanted` turns false once `takeSegmenter` gave up or `cancelLive` ran (deep review);
- `takeSegmenter(): S?`;
- `cancelLive()`;
- `snapshot(): ByteArray`: even length;
- `drop()`;
- `joinLive(timeoutMs: Long): Boolean`: for tests; true once the segmenter thread has ended or never started.

**`SampleAligner`** was removed in the deep review (see "The reader thread").

**Kept as they are:**
- `Audio.pcmToFloats(pcm, length, dest, offset)`, `Audio.floatsToPcm(samples)`, and new `Audio.PAUSE_S = 0.6f`;
- `MicLevel.of(pcm: ByteArray, count: Int): Float` and `MicLevel.loudness(level: Float): Float`.

**A scripted fake detector** for the tests (`FakeDetector` in the test sources), with `windowSize` 512:
- it records each accepted window (its offset into the caller's array, and a copy of the first sample, so order and alignment can be checked);
- segments are scripted as "available once N samples were accepted", or "on flush";
- speech is scripted as a function of samples accepted;
- it counts resets and releases;
- it can throw from `acceptWindow`, `flush` or `reset` on demand.

Test audio can use samples whose value encodes their position (the tests use `index + 1`, exact in a `Float` up to 2^24 samples, about 17 minutes), so a test can tell exactly which samples went into a part.

**Implementation notes (tests prep, 2026-12-21).**
- **What the stubs leave.** The rewritten units keep their declarations with `TODO("PR 3")` bodies, so `compileDebugUnitTestKotlin` passes and the tests fail until the code is written: all of `LiveSegmenter.kt` (with `PartPlanner`, `joinParts`, `startAfter` and `silenceToDrop`) and `SilenceTrimmer.kt` (with `copyAsset`), `Audio.pcmToFloats` and `Audio.floatsToPcm`, `MicLevel.of` (`MicLevel` moved to `MicLevel.kt`, `loudness` unchanged), and the new `VoiceDetector.kt` (`SileroDetector`), `VadPool.kt` and `LiveCapture.kt` (`LiveSink`, `LiveCapture`, `SampleAligner`). `Audio.PAUSE_S` is in place. In the service, `startRecording`, `createLiveSegmenter`, `stopAndTranscribe`, `transcribeLive`, `cancelRecording`, `prepareSamples` (new), `transcribeLocal` and `trimSilence` are stubs; `unloadTrimmer`, `reuseLiveVad`, `returnLiveVad`, `waitOnTrimmerLock` and the old pool fields are gone.
- **Placeholders in the service** (follow this description, but the implementation owns them and may change them): `CaptureSession` keeps the recorder, `active`, `thread`, `latestLevel` and `levelPosted`, plus `val live = LiveCapture<LiveSegmenter>()`; `vadPool = VadPool { SileroDetector.load(SilenceTrimmer.modelFile(this)) }`; `hasLoadedNative` reads `vadPool.loaded`; the prefs listener calls `vadPool.retryLoad()`; `releaseIdleResources` calls `vadPool.release()`; `onDestroy` calls `cancelLive` on the main thread and `vadPool.close()` after `unloadModel()` on the model thread; `abortRecording` and the Whisper branch of `pickTranslation` call `cancelLive` directly; `transcribe` calls `prepareSamples(pcm, trim, normalize)` and fails with "No speech detected" on null. The constants `RECORDER_BUFFER_BYTES`, `SEGMENTER_JOIN_MS`, `MAX_EMPTY_READS`, `EMPTY_READ_WAIT_MS` and `LEVEL_UPDATE_MS` are still in the companion, unused until `startRecording` is written.
- **Inherited lines.** With the stubs, the script reports zero for every file and function in Scope. A line written exactly like an old one is attributed to the old code again (`git blame -C`), so give such lines a new form; for example `sealed class Result {`, `object NoSpeech : Result()`, `class PartPlanner(private val minSamples: Int) {` and `const val MIN_PART_S = 3f` would all count.
- **Departures in the implementation (review round 1).** Where the code differs from the text above, or settles something the text left open:
  - **Cancel (deep review).** `LiveSegmenter` guards its state with plain `synchronized`. Only the segmenter's owner calls `feed`, `finish` and `cancel`: the segmenter thread, or the transcribe worker after the handover. The main thread calls `cancelLive` only before any handover, so it never reaches `cancel()`, and a cancel never overlaps a feed. The round-1 lock-free cancel (a `ReentrantLock`, `tryLock`, and a late cancel carried out after every unlock) is gone. `cancel()` runs `onClosed`, which gives the detector back and may take the pool's lock for a moment.
  - **`SileroDetector` (review round 1)** has a private constructor that takes the vendored `Vad`; `SileroDetector.load(file)` builds it.
  - **Messages (review round 1).** A screen-off cancel shows "Screen off: recording cancelled" for 3 s. A local model that isn't loaded when a decode needs it gives "Couldn't load the local model", and the recording is kept for a retry.
  - **`stopAndTranscribe` (review round 1)** returns at once unless the state is `Recording`, so a second stop (the reader ending by itself, the time limit, a tap) can't start a second worker.
  - **Trim setting (review round 1).** `stopAndTranscribe` reads `trim_silence` on the main thread and hands it to the worker, so a change during the wait doesn't mix the paths.
  - **`joinRanges` (review round 1)** takes an `origin` (default 0): the absolute sample of `samples[0]`, used by live parts whose buffer had its front dropped.
  - **Edge glow level (review round 1).** The service hands the plain `MicLevel.of` value to the budgie and to the edge glows. `BudgieView` applies `loudness` itself; `EdgeGlowView` uses the value as it is, so the glow follows the raw level.
  - **`trimSilence` (review round 1)** catches `Exception` only and then uses the recording untrimmed. An `Error` (out of memory, say) reaches the worker's catch, which ends in `fail` with the recording, so a retry is offered.
  - **`onDestroy` (review round 1).** `vadPool.close()` runs on the model thread. The model executor is process-wide and never shut down, so it does not refuse that work.
  - **Closed sink (review round 1).** `LiveSink` has `closed` (default false). The segmenter thread stops feeding once the sink says it is closed (a part failed), ends, and cancels the sink; the recording then takes the normal path.
  - **Capture buffer (review round 1, deep review).** It grows by about 1.5 times, or to what an append needs if that is more. The round-1 cap at the recording limit plus 5 s (`LIMIT_SLACK_MS`, `capacityLimit`) is gone: it saved at most about 2.5 MB near the end of a 10-minute recording.
  - **Interrupts (review round 1, deep review).** Nothing interrupts the segmenter thread, so `LiveCapture` has no interrupt branch (deep review: the `stopping` flag, the "interrupted before the stop" check and the second catch-up feed are gone). It hands over after the pump's last drain following the stop, which fed every stored sample. `takeSegmenter` returns null at once when the capture was already cancelled. `LiveSegmenter.finish` interrupted still returns `Failed`, cancels the parts still waiting and sets the interrupt flag again.
  - **Temporary VAD (review round 1).** A failed load of a temporary detector (the kept one is out) is not remembered; only a failed load of the kept one makes later checkouts return null until `retryLoad`.
  - **Give back once (review round 1).** Callers give a detector back exactly once per checkout. A second give-back of the kept detector while it isn't checked out is ignored, but one after someone else checked it out again can't be told apart from theirs.
  - **Model copy (review round 1).** `copyAsset` syncs the temporary file to disk before the rename and deletes the other files in the folder on every path, also when the target already exists. `modelFile` checks that the cached path is still a file before returning it.
  - **Decode log (review round 1).** Each local decode of a recording or a live part logs the seconds of audio and the milliseconds it took, never the text.
- **`FakeDetector`** (`app/src/test/.../FakeDetector.kt`) is shared by `LiveSegmenterTest`, `SilenceTrimmerTest` and `VadPoolTest`. `speechSegment(range, pause)` scripts what Silero does: speech from the range's first sample until `pause` (default `PAUSE_S`) after its last, and the segment reported once that pause was accepted. It rejects a window that doesn't fit the array it is given, as the native call would read past it.

## Tests (JVM)

- **`LiveSegmenterTest`:**
  - **Windows:** chunks of 1, 100, 511, 1000 and 1600 samples give the detector exactly `floor(total / 512)` windows, in order, each starting at the right sample. `finish` feeds no partial window and calls `flush` once.
  - **A part:**
    - a scripted 3.5 s segment produces one decode of exactly the padded speech;
    - two segments 1 s apart within a 3 s span become one part with a 0.2 s gap, when the 1 s pause is longer than the padding;
    - parts never share a sample (`startAfter`), checked through the encoded values.
  - **Planner:** short segments wait and go out together; a long one goes alone; `rest` at `finish`; an empty segment is ignored. These rewrite the inherited cases.
  - **Silence:**
    - 10 minutes of audio with no speech, fed in 1600-sample chunks: `heldSamples` never exceeds `2 * keep + chunk`;
    - a part's padding after dropped silence stays inside the kept audio, at the right absolute position.
  - **D1 (§5.2):**
    - a 1 s phrase, then 60 s of silence: one decode of the phrase alone after `LONE_PHRASE_PAUSE_S`, and `heldSamples` bounded afterwards;
    - the same phrase followed by speech just before the limit: one decode of both together;
    - no lone part while the detector is in speech.
  - **`finish`:**
    - all parts give text: `Text(joined, parts)`;
    - no segments: `NoSpeech`;
    - after `cancel`: `Failed`;
    - a second call: `Failed`.
  - **Failure (§5.3):**
    - part 1 fails during the recording: on the next feed no further decode happens, later queued futures are cancelled, and `onClosed` has run;
    - `finish` returns `Failed` without waiting;
    - a null result counts as a failure;
    - so does a cancelled future.
  - **`onClosed` (§5.1)** runs exactly once:
    - after `finish`;
    - after `cancel`, also when cancelled twice;
    - after `flush` throws (and `finish` returns `Failed` without throwing);
    - after `reset` throws.
  - **Feeds after close** are ignored.
  - **Join rules:**
    - the existing cases stay;
    - after a sentence end the first character is upper-cased as a string, so "ß" becomes "SS" (deep review: the code had used the title-case character);
    - the inherited case (sentence ends, empty parts, commas, an empty list) is rewritten.
  - **`startAfter`, `silenceToDrop` and the `SILENCE_KEEP_S` margin:** existing tests kept.
- **`SilenceTrimmerTest`:**
  - **`trim` with the fake:**
    - it resets first;
    - whole windows only, then flush;
    - segments padded, clamped and joined;
    - no segments: null;
    - a recording shorter than one window: null, with no window fed.
  - **`speechRanges`:** padding, clamping at 0 and `total - 1`, merging of overlapping and touching ranges, an empty segment ignored, unsorted input. These rewrite the inherited cases.
  - **`joinRanges`:** gaps of silence, one range, no range. Rewritten.
  - **`copyAsset`:** existing tests kept.
- **`VadPoolTest`:**
  - the first checkout loads once and later checkouts reuse it, reset each time;
  - a checkout while it is out loads a temporary one, which is released when given back;
  - a failed load (null, and a throw) makes later checkouts return null without calling `load`, until `retryLoad`;
  - `release` while out frees on give-back, and while free frees at once;
  - `loaded` follows both;
  - `close`: checkouts return null, and a later give-back releases;
  - a double give-back is ignored (one release);
  - `retryLoad` and `loaded` return at once while a load is blocked in another thread.
- **`LiveCaptureTest`:**
  - **Order:** every appended sample reaches the sink exactly once, in order, whatever the (even) read sizes. The odd-count cases went with `SampleAligner` (deep review).
  - **The reader never blocks:** `append` returns at once while the sink is blocked inside `feed`.
  - **Slices:** a 5 s backlog is fed in slices of at most `sliceSamples`, all from the same `FloatArray` instance.
  - **`create` returns null:** the thread ends (`joinLive`), and `takeSegmenter` returns null.
  - **`takeSegmenter`** returns the sink after every stored sample was fed.
  - **A sink stuck in `feed`:** `takeSegmenter` returns null within the timeout plus a small margin. Once unblocked, the sink gets exactly one `cancel` and no more feeds.
  - **Throwing (§5.1):** `feed` throwing an `Error`, and `create` throwing, are caught. No uncaught exception reaches the thread (checked with an uncaught-exception handler), the sink is cancelled once, and `takeSegmenter` returns null.
  - **`cancelLive`:**
    - it returns at once while `create` is blocked; the sink made afterwards is cancelled once and never fed;
    - after a handover, it cancels that sink.
  - **`snapshot`** holds what was appended, and `drop` empties it.
  - **Growth:** about 1.5 times, or to what a large append needs (deep review: the cap and its test are gone).
  - **`stillWanted` (deep review):** `create` sees true at first, and false after `takeSegmenter` gave up and after `cancelLive`.
- **`SampleAlignerTest`** and **`LiveSegmenterCancelTest`** were removed in the deep review, with `SampleAligner` and the lock-free cancel.
- **`AudioTest`:** the existing tests stay. Added: `floatsToPcm` cuts toward zero (0.9/32768 gives 0, -1.9/32768 gives -1), and `pcmToFloats` with a `dest` that is too small returns a new array of the exact size.
- **`MicLevelTest`:**
  - silence gives 0;
  - half scale saturates to 1;
  - a known amplitude gives its exact value (a constant 256 gives 256/32768 × 8.5);
  - an odd count ignores the last byte;
  - 0 or 1 bytes give 0.

  The inherited case is rewritten, and the `loudness` test stays.
- **`LocalTranscriberIntegrationTest`** (run with `make integration-test`):
  - **Moved to the new API:** the live case uses `LiveSegmenter(SileroDetector.load(...)!!) { ... }`, and the trim case uses `SilenceTrimmer.trim(detector, ...)`.
  - **Three new VAD cases**, needing only `SHERPA_JNI_DIR` and `BUDGIE_TEST_WAV`:
    - positions start at 0 after `reset`, and two passes give the same segments;
    - feeding a trailing partial window before `flush` only makes the segment that is still open longer by those samples (§5.6; before sherpa-onnx v2.0.2 it changed nothing);
    - `release` twice is safe.

## Phone checklist

These are for the pull request's test APK.

1. **Local model, "Transcribe while you speak" on.** Dictate three sentences with short pauses: the text is right, with no doubled word at a join. `adb logcat -s Budgie` shows "Live transcription: N part(s), M while recording".
2. **A short phrase ("Hello there"), 10 s of silence, then a sentence:** the text is right. With D1 (b), the log shows the phrase as its own part.
3. **"Trim silence" on, cloud provider:** a recording of only silence gives "No speech detected" and a retry. Tapping retry sends it untrimmed.
4. **Turn the screen off in the first second of a recording** ("Cancel when the screen turns off" on). The next dictation works normally.
5. **Hold the button, pick English on the arc** with an installed Whisper and no cleanup provider, then speak: the Whisper translation is inserted.
6. **A call or another app takes the microphone** mid-recording: what was recorded is transcribed.
7. **Hold the button while it transcribes:** the retry offers the recording.
8. **Recording limit set to 1 minute:** the warning at 30 s, and the text at the limit.
9. **After idle release** (set it to 1 minute and wait): the next dictation loads the model and works, live parts included.

## Out of scope / follow-ups

- **§5.7, cost growing during long stretches of speech.** The native VAD copies the whole current segment on every call (confirmed in `voice-activity-detector.cc`), and the 30 s maximum bounds it. A later change could feed several windows per native call to cut the copies. That needs a batch method on `VoiceDetector`.
- **Twice the recording in memory, briefly, at the stop.** The snapshot is taken before the capture buffer is freed. This was kept on purpose, so a hold during the wait keeps the recording.
- **The rest of `transcribe`, `retry`, `worker` and `fail`:** PR 9. The model loading: PR 4 and PR 9. `vibrate`, the arc and the level views: PR 5.

## Docs

- **CLAUDE.md, pipeline steps 1–2:**
  - `CaptureSession` and `LiveCapture`;
  - `VadPool` (one VAD for both paths, a failed load remembered until "Trim silence" is switched);
  - `cancelLive` doesn't block;
  - `takeSegmenter`'s real 2 s limit;
  - the final window is not fed (§9);
  - one pause length;
  - a second trim gets its own VAD instead of waiting;
  - `MicLevel.kt`.
- **CHANGELOG:**
  - a long recording with a short phrase and then silence no longer grows in memory;
  - a failure in live transcription can no longer close the app;
  - D1's effect, if any.

## Checks before review

- Unit tests, Lint, and the debug and release builds.
- `inherited_lines.py` shows zero for the files and functions in Scope. It follows lines copied between files (`git blame -C`), so a short line written identically to an old one can still be attributed. Reword any line it flags.
- `make integration-test`, if the models are available. It is the only check of `SileroDetector` against the real native VAD.
- No new R8 keep rule is needed: nothing new is reached by name, and the vendored `Vad` is already kept.
