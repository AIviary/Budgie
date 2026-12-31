# 04 — Local models and downloads

Status: **approved on 2026-12-21, with D1 (b): partial downloads are kept for up to 7 days and continue on a tap.**
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 4. Review findings: [legacy-code-review.md](../legacy-code-review.md) §4.1–§4.10, §6.6, and the download half of §6.7.

This description is the only source for the new code. It says what the code must do, not how the old code did it.

## Scope

Everything between "the user taps a model" and "a recognizer is loaded from it": the catalog, downloading and installing, the foreground service that keeps a download alive, deleting, and turning an installed folder into a sherpa-onnx recognizer. Inherited lines were counted with `scripts/inherited_lines.py` at `36fda0b`: `ModelDownloader.kt` 197, `DownloadService.kt` 50, `LocalTranscriber.kt` 74, `ModelDownloaderTest.kt` 90, `LocalTranscriberTest.kt` 17, `LocalTranscriberIntegrationTest.kt` 138.

### Rewritten from this description

1. **`ModelDownloader.kt`, whole file.** Its inherited lines run through nearly every function, and the catalog's data lines are among them. It is split by job:
   - **`ModelCatalog.kt`** (new): `ModelFile`, `ModelSource`, `Model`, `ModelFamily`, `RemoteFile`, `MODEL_CATALOG`. The catalog's data (names, URLs, commits, sizes, hashes, languages, order) stays byte-identical; only its source shape changes (see "The catalog"). One value is added: the byte size of Parakeet 110M's archive.
   - **`ModelFetch.kt`** (new): the resumable HTTP fetch of one file (`RangeFetcher`, `OkHttpFetcher`, `fetchFile`, the response and resume rules, `Sha256Counter`, the retry policy).
   - **`ModelInstall.kt`** (new): the staging layout, `extractTarBz2`, `installArchive`, `pruneUnusedFiles`, the trash folder, syncing to disk, the space check.
   - **`DownloadFailure.kt`** (new): the failure kinds and how an exception maps to one.
   - **`ModelDownloader.kt`**: the registry of running downloads (reserve, start, cancel, stop, listeners, the pending selection, the last error, delete, `pruneInstalled`), and the download thread that drives the pieces above.
2. **`DownloadService.kt`, whole file**, including `summarizeDownloads`, `DownloadNotification` and `cancelRefusedForegroundStart` (Budgie's, but entangled: their behaviour is kept exactly). (deep review) `cancelRefusedForegroundStart` is gone: `onStartCommand` calls `refuseStart` itself.
3. **`LocalTranscriber.kt`, whole file, except** `detectFamily`, `pick`, `PART_PATTERNS`, `TOKENS` and `defaultThreadsForInstall`, which hold no inherited line and stay verbatim. Everything else in the file has inherited lines mixed with Budgie's (the class, `transcribe`, `decode`, `release`, `create`, `usedFiles`, `hasModelFiles`, the config builder in `detectModelConfig`, `isMultilingualWhisper`, the `scan` cache, `pickTokens`'s comment), and is written again from "Loading a model" below with the same behaviour.
4. **`ErrorMessages.download`** (new function in `ErrorMessages.kt`, which PR 2 rewrote): short messages for download failures.
5. **The model rows' logic (new `ModelRows.kt`)**: one pure function that decides what a model row shows and what a tap does, plus a small binder that keeps a row up to date. Both screens use it (see "The model row: built here, viewed in PR 7"). In `MainActivity.kt` this replaces `ModelRowViews`, `modelSummary`, `onModelAction`, `onDownloadState`, `refreshCard`, `modelRows` and `downloadListener`, and `buildModelRow` is rewritten: it builds the same views as today and hands them to the binder. In `SetupWizardActivity.kt`, `modelOption` is rewritten the same way and `downloadListener` is replaced. The rest of both screens stays for PR 7.
6. **Tests.** `ModelDownloaderTest` and `LocalTranscriberIntegrationTest` are rewritten whole; every case they cover today is kept (listed under Tests). In `LocalTranscriberTest` the inherited cases are rewritten and Budgie's stay. New: `ModelCatalogTest` with a golden file, `ModelFetchTest`, `ModelInstallTest`, `DownloadFailureTest`, `ModelRowsTest`, `DownloadServiceTest` (pure parts only).

The PR is done when the script reports zero for items 1–6 and for the replaced functions of item 5.

### Kept as they are

- `WhisperChunks`, `OnnxMetadata`, `CpuPin`, `CpuClusters`, `CpuAffinity` and their tests (`WhisperChunksTest`, `OnnxMetadataTest`, `CpuPinTest`, `CpuClustersTest`). `TestModels.kt` (test helper).
- `LiveSegmenter.joinParts` as PR 3 left it; `LocalTranscriber` calls it for Whisper's pieces.
- In the service: `loadSelectedModel`, `failedLoad`, `queueLoad`, `reloadModel`, `transcriptionThreads`, `pinnedDecode` and the `CpuPin` calls around loads and decodes (PR 9's). Their calls into this area keep their signatures.
- In `MainActivity`: `confirmDelete`, `deleteModel`, `deleting`, `ensureModelSelected`, `selectModel`, `refresh` (PR 7). They change only where a call into this area changed.

## Behaviour

What the user sees stays the same, except where "What changes" and D1 say otherwise.

### The catalog

Ten models, in this order (the list order on both screens): Parakeet 110M, Whisper Base, Whisper Small, SenseVoice Small, Parakeet Ultra, Canary 180M Flash, Qwen3-ASR 0.6B, and the legacy Parakeet 0.6B v3, Moonshine Tiny and English-only Whisper Base.

- **`archive`** is the install folder's name under `files/models/` and the value stored in the `model_name` pref. It never changes for an existing model.
- **`sizeMb`** is the installed size in decimal MB, shown on the rows and in the delete dialog. For a model of loose files it is within 1 MB of the sum of its file sizes.
- **`accuracy`** is one word (`Accuracy`: Excellent, Good, Fair, Basic), shown as "Good accuracy". **`languages`** is a display string.
- **`legacy`**: not offered for download; shown only while installed, so it can be used or deleted.
- **`family`**: how sherpa-onnx loads it (`NEMO_CTC`, `NEMO_TRANSDUCER`, `WHISPER`, `MOONSHINE`, `SENSE_VOICE`, `CANARY`, `QWEN`). An installed catalog model is configured by its family, never by guessing.
- **`source`**, one of:
  - **Loose files** from Hugging Face: a `baseUrl` pinned to a 40-hex commit (`…/resolve/<commit>`), and per file its name, byte size and SHA-256. Only the int8 weights and the tokens are listed. Downloading these is faster than decoding a bz2 archive on the phone.
  - **An archive** (`<archive>.tar.bz2` from the sherpa-onnx `asr-models` GitHub release), with its byte size and SHA-256. Only Parakeet 110M, which has no complete mirror. Its size, **104 337 827 bytes**, is new: it was read from the release on 2026-12-21, and the file then hashed to the pinned SHA-256. The archive holds `./<archive>/model.int8.onnx`, `tokens.txt` and two test WAVs.
- **`downloads`**: the files to fetch, each as `RemoteFile(url, fileName, size, sha256)`: for loose files `"$baseUrl/$name"` per file, for the archive one entry named `<archive>.tar.bz2`.

The golden file under Tests pins every value. **Source shape:** the new catalog must not reproduce the old source lines (`git blame -C` attributes an identical line to its old commit even in a new file). Use named arguments or another layout, then check with the script.

### Starting a download (main thread)

`DownloadService.start(ctx, model, select: Boolean): StartResult` is the only way a screen starts one. In order:

1. **Space check (§4.2, new).** (review round 1) A model that is already downloading skips this step and goes to step 2, which gives `ALREADY_RUNNING`: an error on a row that is still downloading would be wrong (departure from the first draft, which checked space first). `required = requiredBytes(model, presentBytes)` against `filesDir.usableSpace` (a `statfs`, fast enough for the main thread). `presentBytes` counts what a kept partial download already holds (D1). (deep review) The free space counted is `usableSpace` less what every other model in the running set still has to fetch: its total size minus the bytes of it already on the phone (as its last progress counted them; a reservation whose thread hasn't started counts its whole size), read under the registry lock. Two large downloads that each fit alone can no longer both start and fill the phone. Too little space: nothing is reserved, the pending selection is left alone, the model's last error becomes the `NoSpace` message, listeners get `Error(message)`, a toast shows it, and the result is `NO_SPACE`.
2. **Reserve.** If the model is already downloading, the result is `ALREADY_RUNNING` (and, with `select`, step 3 still runs: picking a downloading model again still asks for it). Otherwise the model enters the running set as `Downloading(0f)` at once, so the row shows the download before the service starts and a second tap can't start a second download. Its last error is cleared.
3. **Select when done.** With `select`, `selectWhenDone(model)` runs here, before the service starts, so a refused start can take it back (§4.1).
4. **Start the service** with `startForegroundService`. If Android refuses (it throws): `refuseStart(model, CantStart)` (below), a long toast "Downloads can't start right now. Try again later." (review round 1), result `REFUSED`.
5. Otherwise `STARTED`.

**`refuseStart(model, failure)` (§4.1, §6.6, new).** Under the registry lock: the model's reservation is dropped only if its download thread hasn't started; the pending selection is cleared if it names this model; the last error becomes the failure's message. Then listeners get `Error(message)`. Downloads that were already running are not touched. (review round 1) A reservation the user already cancelled with ✕ ends as `Cancelled` instead: no last error, listeners get `Cancelled`. If the model's own download thread already runs, `refuseStart` does nothing at all for it: no error, no event, the selection stays (a refused second start of a running model must not show an error on a row that is still downloading). (deep review) The same when the model has no reservation any more (`stopAll` already refused it, with its own message): a late refusal must not replace that error, post a second `Error` or toast again. `refuseStart` returns whether it refused anything.

### The service (`DownloadService`)

A foreground service of type `dataSync` that keeps the process alive while downloads run. It does no download work itself.

- **`onCreate`:** creates the notification channel `downloads` ("Model downloads", importance low), registers its download listener, takes a partial wake lock `Budgie:download` (not reference counted) for one hour.
- **`onStartCommand(intent)`:**
  - The **Cancel action** (`io.github.oorgalorg.budgie.CANCEL_DOWNLOADS`, sent only by the notification): `cancelAll()`; if nothing is running any more and `stopSelfResult(startId)`, remove the notification. `START_NOT_STICKY`.
  - Otherwise renew the wake lock, find the catalog model named by the `archive` extra, and call `startForeground(1, notification, FOREGROUND_SERVICE_TYPE_DATA_SYNC)` with the current summary (or "Downloading <name>", indeterminate).
  - **If `startForeground` throws** (review round 1): the caller of `start` already got `STARTED`; only `startForegroundService` throwing gives `REFUSED`. (Android 15+'s `ForegroundServiceStartNotAllowedException` once the day's `dataSync` time is used up; uncaught it would end the process and the accessibility service with it): `refuseStart(model, CantStart)` for this start's model only, and the same toast if that refused something ((deep review): a reservation `stopAll` already ended gets no second toast; neither does a start without a model), then `stopSelf(startId)` if nothing is running. `START_NOT_STICKY`. See §4.10.
  - Otherwise `ModelDownloader.download(env, model)`; with no model and nothing running, stop as above. (review round 2) When `download` returns false (no reservation any more, or the model's thread already runs) and nothing is running, the service stops too: `stopSelfResult(startId)`, and if that stopped it, the notification is removed and the wake lock released. Otherwise a late start for a dropped reservation left both behind. (review round 3) Whether the model was reserved is read before the call: only a model that wasn't leaves the service's set of its own downloads at once; a reserved one (cancelled before its thread, or a thread that didn't start) has posted its end event, whose toast and removal the listener does.
  - Always `START_NOT_STICKY`: a killed download is not restarted by Android.
- **`onTimeout(startId, fgsType)`** (Android 15+, the daily `dataSync` limit): set `stopping` (review round 1), `stopAll(TimeLimit)`, remove the notification, `stopSelf()`. While `stopping`, events don't post the notification again: the service is no longer in the foreground, so `stopForeground` wouldn't remove it. A successful `startForeground` clears `stopping`. With D1 (b), the partial data is kept and the rows say "Tap to continue later"; with (a), this is `cancelAll()` as today.
- **The listener** (called on the main thread):
  - (review round 2) ignores `Paused` (an event of the cleanup, nothing runs for it);
  - toasts: `Done` → "<name> ready"; `Error` → "<name>: <message>"; `Cancelled` → "<name>: download cancelled". None for progress. (review round 1) `Error` and `Cancelled` are toasted only for downloads this service started (`onStartCommand` handed them to `download`): a refused start or a `NoSpace` before the service started was already toasted by `start`, and a second toast would repeat it (departure from the first draft).
  - `Done` and the model is the selected one (`model_name`): `WhisperAccessibilityService.instance?.reloadModel()`, so a model downloaded to be used loads now, not at the next service start.
  - renews the wake lock if the last renewal is more than 60 s old;
  - computes `summarizeDownloads(activeDownloads())`; posts it only when it differs from the last one posted (new: today every event posts) and not while `stopping`; with none left, `stopSelfResult(lastStartId)`, remove the notification, and cancel notification ID 1 too (review round 1).
- **`onDestroy`:** unregister, cancel notification ID 1 (review round 1), drop pending main-thread work, release the wake lock.
- **The notification** (ID 1, which no other notification uses): small icon `stat_sys_download`, the summary's title, text "N%" or "" when indeterminate, a progress bar, ongoing, alert once. Tapping it opens `MainActivity` (`PendingIntent` request code 0, immutable). Its "Cancel" action sends the Cancel intent to the service (request code 1, immutable).

**`summarizeDownloads(active, catalog = MODEL_CATALOG): DownloadNotification?`**, unchanged:
- none running: null;
- one: `Downloading(p)` → ("Downloading <name>", p×100 clamped to 0–100, determinate); `Extracting` → ("Installing <name>", 0, indeterminate); a name not in the catalog shows its archive;
- several, all extracting: ("Installing N models", 0, indeterminate);
- several otherwise: ("Downloading N models", the mean of each one's percent, with an extracting one counting 100, determinate).

### The download (one thread per model)

`ModelDownloader.download(env, model): Boolean` runs on the main thread (from `onStartCommand`) and returns false if that model's thread is already running. (review round 1) It also returns false, and starts nothing, when the model has no reservation: a late `onStartCommand` for a reservation that was dropped (refused, stopped) must not start a download. If `Thread.start` throws, the reservation and the model's pending selection go, the last error becomes the `CantStart` message and listeners get `Error`: the row never stays at "Downloading 0%". A cancel that came before the thread started is honoured here: the reservation goes, the pending selection for it is taken, listeners get `Cancelled`, and no thread starts. What an earlier attempt kept goes too, like after any cancel: the paused record is dropped and the staging root trashed (deleted on a thread of its own, or right here if that thread can't start, so a model deleted in place never stays busy). A cancelled reservation that `refuseStart` ends keeps it; the row then says "Paused". Otherwise it starts a thread named `Budgie:download` that:

1. **Checks space again**, as in step 1 of "Starting a download" (the staging folder may have changed since), (deep review) also less what the other running downloads still have to fetch. (review round 1) This check comes before the staging root is created, so a refusal leaves no empty folder. Then the staging root is created if needed and its modification time is set to now: the 7 days a paused download is kept count from its last attempt, also one that wrote nothing.
   - (review round 1) When the staging root already held data (a download continuing an earlier one), each finished file is hashed once before it is trusted; one that doesn't match its pin is deleted and fetched again. (deep review) `fetchFile` always hashes a finished file it finds: one is only there when the staging root held data, so the `checkFinished` switch is gone. (review round 2) Before that hashing starts, the bytes already present are reported as progress, so the row shows them at once; while files are hashed or fetched again the reported progress doesn't drop below that figure. A finished file of an older app version may have been written without syncing, or a new catalog commit may pin another file of the same size. Without earlier data nothing is hashed twice.
2. **Fetches each file of `model.downloads`, in order,** into the staging folder (layout below), resuming where possible ("Fetching one file").
3. **Archive models: extracts** the archive into `unpacked/` ("Extracting"), reporting `Extracting` first.
4. **Installs** ("Installing").
5. **Ends** ("The end of a download").

**Staging layout (§4.9: the archive leaves `cacheDir`).** All of a download lives under `files/model-downloads/<archive>/` (the staging root), on the same file system as `files/models/`, so the install is a rename:
- each file is written as `<fileName>.part`, and renamed to `<fileName>` once its size and SHA-256 matched and it was synced. A file without `.part` is therefore complete and verified;
- an archive model also has `unpacked/` for its extracted tree;
- a model of loose files is installed by renaming the staging root itself; an archive model by renaming `unpacked/<archive>` (or `unpacked/` when the archive has no top-level folder), after which the staging root is deleted.

**Progress.** `Downloading(fraction)` where fraction = bytes fetched or already present / the sum of all `downloads` sizes. A new value is published only when the whole percent changes. See "Events" for how it reaches the screens.

### Fetching one file

For one `RemoteFile` with a `.part` file and a `Sha256Counter`:

1. **Where to start.** `from = startOffset(part.length(), size)`: the part's length, or 0 if the part is longer than the file should be (then the part is truncated). If the counter has not hashed exactly `from` bytes (a new process, or a write that failed mid-chunk), it is primed by reading the first `from` bytes of the part through it. A part already of full size goes straight to step 5.
2. **Request.** `GET url` with `Accept-Encoding: identity` (sizes and offsets then count the same bytes; OkHttp also adds no gzip when `Range` is set), plus `Range: bytes=<from>-` when `from > 0`. Redirects are followed (Hugging Face and GitHub both redirect to a CDN), and OkHttp keeps the `Range` header on them. The OkHttp call is registered for the model, so a cancel stops a stalled read at once. A cancel between the check and the registration is caught by checking again after registering.
3. **Response,** decided by `planResponse(from, size, code, contentRange, contentLength)`:
   - **206** with `Content-Range: bytes <from>-<size-1>/<size or *>` and, if given, `Content-Length` = `size - from`: **append**.
   - **200**: the server sent the whole file (it ignored `Range`, or `from` was 0). If `Content-Length` is given and isn't `size`: **damaged** (the wrong file; nothing is written). Otherwise **restart**: truncate the part to 0, reset the counter, write from the start.
   - **206** with any other range (another start, another total), or without a readable `Content-Range`: **restart from 0** with a fresh request without `Range`, once per file per download; a second time it is **damaged**. (tests prep) This is `ResponsePlan.Refetch`: the response is dropped, the part is deleted, the counter reset, and the next request starts at 0. It is not a retry: no wait, and the retry count is unchanged.
   - **416** (range not satisfiable): **restart from 0**, as above (`Refetch`). (deep review) A part that is already complete never gets here: step 1 sends it to step 5 before any request, so `ResponsePlan.Complete` is gone.
   - **Anything else** (other 2xx, 3xx left after redirects, 4xx, 5xx): the failure `Http(code)`.
4. **Copy.** Read the body in 64 KiB chunks. Before each chunk, check for a cancel. Write each chunk to the part (an unbuffered append, so "bytes written" and "bytes hashed" stay equal), then update the counter, then report progress. **Size (§4.2):** a body that would take the part past `size` stops at once as **damaged**. A body that ends before `size` is a dropped connection (`ConnectionLost`), which resumes.
5. **Verify.** At full size: sync the part to disk (`FileDescriptor.sync()`), compare the counter's SHA-256 with the pinned one (case-insensitive hex).
   - **Match:** rename `<name>.part` to `<name>`.
   - **Mismatch:** delete the part. If its bytes came from more than one response (a resume, or a part from an earlier attempt), start once more from 0 ((deep review) tracked as one flag: set when the part was there at the start, or when a response is appended at an offset above 0): a resumed file can carry bytes the phone lost in a power cut. Otherwise, or a second time, the failure is **damaged**.

**Read errors** (review round 1). An `IOException` thrown while the body is read is `ConnectionLost` and resumes (a reset HTTP/2 stream surfaces this way); a cancel or stop is still told apart first by the marks.

**Damaged** (review round 1). A failure of kind `Damaged` touches only this file: the files verified before it stay in the staging root. (review round 2) The part itself is deleted only when bytes it holds were found bad: a hash mismatch, or a body that runs past the size while it is written. A 200 of the wrong length (nothing of it is written) and a second unusable range keep the part as it was.

**Retries within a download.** A retryable failure (`ConnectionLost`, `Offline`, `Http` 408, 429 or 5xx) is retried with the same counter and part, so it resumes with `Range`:
- waits of 2 s, 5 s and 15 s before the 1st, 2nd and 3rd retry without progress; after that the failure ends the download;
- an attempt that got the part at least 1 MiB past the furthest it reached earlier in this fetch resets the count, so a long download on a flaky connection keeps going; the failure that ends such an attempt then counts as the 1st retry (a 2 s wait), so cuts after 100 B, 100 B, 1 MiB + 50 kB and 100 B wait 2 s, 5 s, 2 s, 5 s. (review round 1) Progress used to be "wrote 1 MiB in this attempt"; a server or proxy that ignores `Range` restarts from 0 each time and wrote more than 1 MiB on every attempt, so the retries never ended. Now restarts that never get further than before run out after 2, 5 and 15 s. (review round 2) The fetch's own deliberate starts from 0 (the one fetch again after a hash mismatch, a `Refetch`, a part longer than the file) set the furthest point back to 0, so the attempts after them count their progress from there; a 200 that restarts (the server ignored `Range`) doesn't;
- a cancel or stop ends a wait at once.

Damaged, `Http` 4xx other than 408 and 429, disk full and install failures are not retried.

**How the hash continues.** `Sha256Counter` wraps one `MessageDigest` and the number of bytes it has seen. In one process it lives as long as the download, so a retry continues it without reading anything again. When it doesn't match the part's length (a new process with D1 (b), or a chunk half-written before a failure), it is rebuilt by reading the part once: about a second per 500 MB of flash, and only on a resume.

### Extracting (archive models)

`extractTarBz2(archive, outDir, checkCancelled)`:
- `outDir` is created; the archive is read through bz2 and tar, and its file stream is closed even if the bz2 reader's constructor throws (it reads the header).
- **Path traversal:** every entry's canonical path must be `outDir`'s canonical path or start with it plus a separator; anything else throws `IllegalArgumentException` and nothing more is written. A sibling folder with the same prefix (`out-evil`) is outside.
- **Directories** are created. **Regular files** are written in 64 KiB chunks, with `checkCancelled()` before each entry and before each chunk (§4.8: a large entry no longer runs to its end after a cancel), and synced before they are closed.
- **Links and special entries** (symbolic and hard links, character and block devices, FIFOs, anything that isn't a directory or a regular file) are **skipped** (tests prep: decide by the entry's type flag, `LF_NORMAL` or `LF_OLDNORM`; commons-compress's `isFile()` is also true for a FIFO or a device): nothing is written for them, and the entry's name is logged (§4.8). Today they become empty files. If a skipped entry was a file the model needs, the install fails with "no usable model".
- bz2 or tar format errors are failures of kind damaged. (review round 1) The download then deletes the archive and `unpacked/` (they are what is damaged); a cancel or stop during extraction doesn't.

### Installing

`installArchive(staging, archive, target)` (archive models) and the loose-file install share these steps:
1. The model folder is `staging/<archive>` if that is a folder, else `staging` itself (archive models); the staging root (loose files).
2. It must hold a model Budgie can load (`LocalTranscriber.hasModelFiles`); otherwise `IOException("Archive contains no usable model")`, failure kind install failed, and `target` is not touched.
3. `pruneUnusedFiles(folder)`: delete everything the recognizer doesn't load (full-precision copies, test recordings), keeping the marker. Files are compared by canonical path. Whisper Base shrinks from 433 MB to 161 MB this way.
4. Every file in it is already synced (fetch and extraction sync each one). (review round 1) The folder itself is synced (`syncDirectory(folder)`), so the files' names are on disk before the marker. The marker `.installed` is written and synced (§4.7). By POSIX, a marker on disk then means its files are too.
5. **Move into place:** if `target` exists (a broken older folder), it is first renamed into the trash folder; (review round 2) if that rename fails, the old folder is deleted in place on the download thread, its marker first, and the install goes on (round 1 failed the install instead; this reverses it). What couldn't be deleted makes the rename below fail. Then the folder is renamed to `target`. A failed rename is the failure install failed. After the rename, the `files/models/` directory is synced (best effort, through `android.system.Os`; an error is ignored).
6. The old target in the trash is deleted after the move, outside any lock.

So `files/models/<archive>` is either absent or complete with its marker, also after a power cut.

### The end of a download

In **one** block under the registry lock (§4.5):
- the model leaves the running set, the cancel and stop marks and the registered call;
- the result is fixed: `Done`; `Cancelled` if a cancel mark was set (a cancelled OkHttp call fails with its own `IOException`, which must still count as a cancel); else `Error(message)` with the failure's message, which also becomes the model's last error;
- the pending selection is taken if it names this model and the result isn't `Done`. (review round 2) For `Done` it is taken after the selection write below.

(review round 1) Also in that block: the paused fraction is recorded or cleared, and a staging root that isn't kept is renamed into the trash. (review round 2) If that rename fails, the model is put in the `deleting` set under the lock, and the folder is deleted in place outside it (see "Deleting a model").

Then, outside the lock, in this order (review round 1):
- **Selection.** Done and the pending selection was this model: `model_name` is written before any listener hears of it, so every listener sees the new selection. (review round 2) Only after that write is the pending selection taken (if it still names this model), so a screen never sees neither; a write that throws is logged, the selection is still taken and the event still posted. (deep review) The check, the write (`apply`) and taking the selection are one block under the registry lock: a pick by hand clears the pending selection under the lock before it writes `model_name`, so the download can no longer overwrite it.
- **Events:** listeners get the result.
- **Files,** last: the trashed folder is deleted. A recursive delete can take a while; before, the row still showed "Downloading" meanwhile and the service could stop before `Done` arrived, losing the reload and the toast.

**Which files stay** (review round 1). Done: the staging root is gone with the install. Cancelled: the staging root is trashed. Error or stop: with D1 (b) the staging root stays when it holds data of the model (`presentBytes > 0`), also after `Damaged` (the damaged part already deleted itself; the verified files stay); `InstallFailed`, and a staging root that holds nothing (a failure before any byte), are trashed. The `kept` flag of the message is "the staging root stays". With (a) it is deleted like a cancel.

**When the end itself throws** (review round 1) (an `OutOfMemoryError`, say): the minimal end still happens: the model leaves the running set, the pending selection is taken (if the result wasn't fixed yet, it becomes `Error(Unknown)`, which is also the last error), and the result is posted unless it already was.

A tap on "retry" in the window between the end and the events can no longer have its `selectWhenDone` consumed by the old thread: the old thread took the selection before the new reservation could be made.

### Cancel, stop, refused start

- **`cancel(model)`** (main thread, from a row's ✕ or the notification): only for a model in the running set. Marks it cancelled under the lock, then cancels its OkHttp call and wakes a retry wait outside the lock. The thread ends with `Cancelled` and leaves nothing on disk. A reservation whose thread hasn't started is ended by `download` (above).
- **`cancelAll()`**: `cancel` for every running model.
- **`stopAll(failure)`** (new, `onTimeout`): like `cancelAll`, but each ends with `Error(failure message)`, and with D1 (b) keeps its data. (review round 1) A reservation whose thread never started is ended with `refuseStart(model, failure)`: it leaves the running set, its pending selection goes, and it gets `Error` (or `Cancelled` if ✕ came first). Without this it would wait for a service start that won't come (departure from the first draft, which only stopped running threads).
- (deep review) `cancelReservation(model)` is gone: nothing in the app called it. Tests end a reservation the way the app does (✕, then the service start that finds it cancelled).
- **`discardPartial(model)`**: the row's `PARTIAL` delete. Refused (nothing happens) while the model is in the running set (review round 2: or in `deleting`); otherwise the staging root is renamed into the trash under the lock and deleted outside it, and the model's paused fraction and last error are cleared.
- **Refused start:** `refuseStart` above.

### Deleting a model (§4.6)

`delete(ctx, model): Boolean` runs on the caller's worker thread (`MainActivity.deleteModel` already uses one).
- Refused (false) while the model is in the running set.
- Under the lock: rename `files/models/<archive>` to `files/model-trash/<archive>-<unique>`. The model is gone from `availableModels`, `isInstalled` and the service's next load at that instant, and a dictation can't load half of it.
- Outside the lock: delete the trash entry.
- If the rename fails, the marker is deleted first and then the folder in place, so a delete cut short never leaves a folder that still counts as installed by its marker. (review round 2) The marker goes under the registry lock, right after the check that the model isn't busy, and the model goes into a `deleting` set there; the recursive delete runs outside the lock, and the model leaves `deleting` under the lock when it is done. A model in `deleting` is busy: `reserve` refuses it, `prepareStart` gives `ALREADY_RUNNING` (without the space check or the selection), and `delete` and `discardPartial` refuse it; (review round 3) `isInstalled` is false for it, and `prepareStart` checks `deleting`, reserves and notes the selection in one locked block, so a delete that starts between its checks never leaves a refused start with a selection. Every removal that was set up is carried out in a `finally` (the end of a download, the cleanup, each removal on its own there), so a throw in between never leaves a model in `deleting`. The same holds for every other fallback delete (the end of a download, `discardPartial`, the cleanup). Round 1 held the lock for the whole delete, which could stall every screen for as long as it took.
- True when the folder is gone (also when it wasn't there).

A model in memory keeps working: sherpa-onnx has read its files at load.

### Cleaning up (`pruneInstalled`, a background thread)

(review round 2) `MainActivity` and `SetupWizardActivity` start it on every creation, a rotation and a restore from saved state included: a cleanup that a rotation cut short, or a restore in a new process, would otherwise leave paused rows unshown. `BudgieApp` starts it once at process start. So the 7 days are checked when Budgie starts or its settings open. Each of these threads catches any `Throwable`. Both screens refresh their rows on the main thread once it is done (if the screen isn't destroyed): it is what finds paused downloads from an earlier run, and the rows were drawn before. Each step below is caught on its own (any `Throwable`, review round 2), so one that fails doesn't skip the rest. It is cheap when there is nothing to do:
1. **Installed catalog models** not in the running set: `pruneUnusedFiles` (installs from before pruning existed). An installed folder without the marker whose files are detectable (an install older than the marker) gets the marker, synced (new), so `isInstalled` is one file check from then on. (review round 1) The check and the marker write happen under the registry lock (a tiny file), so a `delete` can't take the folder in between. (deep review) The sync could hold the lock while the main thread waits for it, so the marker is now written and synced outside the lock, then checked again under it: if the model became busy (a download, or a delete in place) or its files are no longer detectable, the marker is deleted again. A delete that renamed the folder meanwhile takes the marker with it, or makes the write fail (the step's error is logged).
2. **Leftovers** in `files/model-downloads/`: for each folder, under the lock, check that its model isn't in the running set and, unless D1 (b) keeps it, rename it into the trash. (review round 1) The whole decision (does the folder still exist, is the model installed, its age and its fraction) is made under the lock from what is on disk then, so a download that ended a moment ago can't leave a stale paused value. With D1 (b), a folder is kept when it belongs to a catalog model that isn't installed and its newest file is less than 7 days old; its paused fraction is recorded for the rows, and (review round 2) once the lock is released, listeners get `Paused(fraction)` for that model, so rows already bound show it. Anything else is trashed. "Newest file" is the newest modification time of the folder and everything in it, which each download attempt sets on the folder (review round 1); exactly 7 days (`PARTIAL_KEEP_MS`) is trashed. A running model's folder is kept whatever its age, also without D1 (b).
3. **Old archive location:** `cacheDir/*.tar.bz2` left by earlier versions are deleted.
4. **The trash** (`files/model-trash/`) is emptied, outside the lock (§4.4).

No folder is deleted while the registry lock is held (review round 2: the in-place fallback too, through `deleting`); the lock covers the check, a few file checks and a rename ((deep review) the marker is written outside it).

### Events

`addListener(listener)` / `removeListener(listener)`, with `listener: (Model, DownloadState) -> Unit`.

- **States:** `Downloading(progress: Float)`, `Extracting`, `Done`, `Error(message: String)`, `Cancelled`; (review round 2) and `Paused(progress: Float)`, only ever an event of the cleanup, never a running state. `state(model)` gives a running model's current state (`Downloading` or `Extracting`), or null. `activeDownloads()` is a snapshot of all running models, reservations included.
- **Thread (new):** listeners are called on the main thread, through `ModelDownloader.callbackExecutor` (the main looper in the app, a direct executor in tests). Today they are called on the download thread, and each listener posts to the main thread itself.
- **Order:** a model's events arrive in the order they happened.
- **`Paused`** (review round 3): posted by the cleanup after it released the registry lock, for each paused download it recorded. It can therefore arrive after a newer `Downloading` event of the same model (a tap that started a download in between). That is harmless: a row handles it like any non-end event and re-reads the live state (`state`, `pausedProgress`), so it shows the running download. The service ignores `Paused`.
- **Coalescing (§6.7, new):** a progress event is posted only if none is already waiting for that model; when it runs, it reads the model's latest progress. So a busy main thread gets one progress update per model, never a queue of them. A progress event that runs after the model left `Downloading` is dropped. State changes (`Extracting`, `Done`, `Error`, `Cancelled`, `Paused`) are never dropped.
- **Guarded:** each listener call is wrapped; one that throws (any `Throwable` (review round 1)) is logged and the others still run. `callbackExecutor` is `@Volatile`.

### Queries

All are cheap and safe on the main thread:
- `isInstalled(ctx, model)`: the marker exists, or (older installs) the folder exists and `LocalTranscriber.hasModelFiles` finds a model.
- (deep review) `modelDir(ctx, model)` is gone: nothing called it.
- `lastError(model)`: the message of the model's last failed download or refused start, kept until its next download is reserved. Kept here because the screen may be closed when the download fails.
- `pausedProgress(model): Float?` (D1 (b) only): the fraction a kept partial download holds, or null.
- `pendingSelection()`, `selectWhenDone(model)`, `clearPendingSelection()`: as today. Only the latest request counts; a failed, cancelled or refused download drops its own.
- `activeCount()`.

### The model row: built here, viewed in PR 7

**Decision: PR 4 builds the row's logic and its update path, and both existing screens use them. PR 7 builds the single row view.**

Why:
- §4.3's three differences (the assistant never shows the error, it hard-codes its progress strings, a tap during a download does different things) are all logic, not layout. Fixing them here means the new error messages, the refused-start fix and the "paused" state (D1) reach both screens in the PR that creates them, and the phone checklist for downloads covers both screens at once.
- §6.7 (a full screen refresh per percent) is fixed by the update path, which also belongs with the event coalescing.
- The views are built with `settingsRow` (PR 6 rewrites it) and the assistant's `option` (PR 7 rewrites it, and may redesign the assistant). Building one row view now would tie PR 4 to two helpers that change after it, and PR 7's redesign may change how the row looks. PR 7 builds the one view on top of this logic.

**`modelRowState(input): ModelRowState`** (pure). Input: the model, whether it is installed, its download state, its last error, its paused fraction, the selected archive (`model_name`), the pending selection, whether the host is deleting it, and the style (`LIST` for the main screen, `SETUP` for the assistant). Output:

| Field | Rule |
|---|---|
| `visible` | false for a legacy model that isn't installed; in `SETUP`, false for every legacy model |
| `radioVisible` | `LIST`: installed. `SETUP`: always |
| `checked` | `LIST`: installed and selected. `SETUP`: the pending selection, or the selected model when none is pending, is this model |
| `progress` | `Downloading(p)` → percent `floor(p×100)` clamped to 0–100; `Extracting` → indeterminate; otherwise hidden |
| `subtitle` | `Downloading` → `Progress(percent)` ("Downloading: N%", the `download_progress` string); `Extracting` → `Installing` ("Installing…", the `installing` string); not installed with a last error → `Failed(message)`, shown in the theme's error color, without the old "Error: " prefix (the messages are sentences now); not installed with a paused fraction (D1 (b)) → `Paused(percent)`, "Paused at N%. Tap to continue."; otherwise `Info(text)`: `LIST` "<quality> · <sizeMb> MB\n<languages>", `SETUP` "Installed · <languages>" or "<sizeMb> MB · <languages>" |
| `button` | `CANCEL` ("Cancel download of <name>") while running; `DOWNLOAD` ("Download <name>") when not installed, not legacy, not running; `NONE` when installed. Both styles (new for `SETUP`, which had no cancel) |
| `delete` | `LIST` only: `INSTALLED` ("Delete <name>") when installed, not running and not being deleted; `PARTIAL` ("Delete the paused download of <name>") for a paused partial (D1 (b)); else `NONE` |
| `tap` | being deleted → `NONE`; installed → `SELECT`; running → `PICK`; legacy → `NONE`; otherwise → `DOWNLOAD` |

What a tap does (the binder): `SELECT` clears the pending selection and, if the model isn't the selected one, writes `model_name` and calls `reloadModel()`, then the host refreshes. `PICK` calls `selectWhenDone(model)` (today the main screen showed "already downloading"; now both screens pick it, as the assistant did). `DOWNLOAD` asks for the notification permission on Android 13+ if missing (request code 2, as today), then `DownloadService.start(ctx, model, select = true)`. The `CANCEL` button calls `cancel(model)`; `DOWNLOAD` acts like the tap. Delete `INSTALLED` goes to the host's existing confirm dialog; `PARTIAL` discards the partial (`discardPartial(model)`, on a worker thread) without a dialog.

**The binder (`ModelRowBinder`)**: the host builds each row's views as it does today and hands the binder the parts (row, subtitle, progress bar, radio, and the action and delete buttons where the style has them). The binder listens to download events while the host is resumed. On a progress event it updates only that model's progress bar and subtitle: no `isInstalled`, no other row, no `refresh()`. On `Extracting` it recomputes that row. (review round 1) On an end (`Done`, `Error`, `Cancelled`) it recomputes every row: in `SETUP` the radio shows the pending selection, and an end that drops it (a cancel, a failure, a refused start) must move the check back to the selected model. On `Done` it also asks the host to refresh, since the selection may have changed. `pruneThenRefresh()` runs the cleanup on a background thread and refreshes the host afterwards. A cleanup asked for while another runs (the one of the process start) waits for that one and does no more, so the refresh still comes after a finished cleanup. The cleanup thread then reads `availableModels` once, which fills the scan's cache off the main thread.

### Loading a model (`LocalTranscriber`)

**`create(modelDir, numThreads, language = ""): LocalTranscriber?`**, on the model thread:
- null, with a log line, if the folder doesn't exist or `detectModelConfig` doesn't recognise it;
- otherwise builds sherpa-onnx's `OfflineRecognizer(assetManager = null, config)`; logs "Loaded model: <folder name> (<n> threads)";
- an `Exception` from the native side is logged ("Failed to load model: <message>") and gives null. An `Error` (out of memory, a missing native library) is not caught: the service's `loadSelectedModel` handles it in its `finally` (it unpins the model thread and records the failed load).

**`detectModelConfig(dir, numThreads, language = ""): OfflineRecognizerConfig?`** lists the folder once. Null without a tokens file (`tokens.txt`, or `<name>-tokens.txt`, the shortest match), except for Qwen3-ASR, which has a `tokenizer/` folder instead. The family is the catalog model's (the folder is named after its `archive`: no file is read), else `detectFamily` (kept verbatim):
- `preprocess` present: Moonshine;
- encoder + decoder + joiner: NeMo transducer, only if the encoder's `model_type` starts with `EncDec`;
- `conv_frontend`: Qwen3-ASR;
- encoder + decoder: Whisper, only if the encoder's `model_type` starts with `whisper`, or Canary, only if it is `EncDecMultiTaskModel`;
- a single `model`: NeMo CTC, only if its `model_type` starts with `EncDec` and contains `CTC`, or SenseVoice, only if it is `sense_voice_ctc`;
- otherwise unknown (logged with the folder's file names).

File names come from `pick` (kept): `<part>.onnx` or `<part>.int8.onnx`, optionally with a `<name>-` prefix; int8 preferred; `.ort` never. Then the config, all paths absolute, `tokens` and `numThreads` set:
- **Moonshine:** `preprocessor` ← `preprocess`, `encoder` ← `encode`, `uncachedDecoder` ← `uncached_decode`, `cachedDecoder` ← `cached_decode`; null if one is missing.
- **Whisper:** `encoder`, `decoder`, `language` = the argument ("" detects; sherpa-onnx's default "en" makes a multilingual Whisper translate into English), `task = "transcribe"`, `tailPaddings = 2000` (with the default 1000, Whisper Base drops the last sentence), `modelType = "whisper"`.
- **NeMo transducer:** `encoder`, `decoder`, `joiner`, `modelType = "nemo_transducer"`.
- **NeMo CTC:** `nemo.model` ← `model`.
- **SenseVoice:** `senseVoice.model` ← `model`, `language` = the argument if it is `zh`, `yue`, `ja`, `ko` or `en` (sherpa-onnx refuses any other), else "" (detect).
- **Canary:** `encoder`, `decoder`, `srcLang` = `tgtLang` = the argument if it is `en`, `de`, `fr` or `es`, else the phone's language if it is one of them, else `en`: it can't detect, and another target translates.
- **Qwen3-ASR:** `convFrontend` ← `conv_frontend`, `encoder`, `decoder`, `tokenizer` ← the folder (null without its three files), `maxNewTokens = 256`. The language goes to each stream as the option `language`, by its English name.

**`usedFiles(dir, archive): List<File>?`**: the files that config loads (tokens and every non-empty model path), or null if there is no model. **`hasModelFiles(dir, archive)`**: a config can be built (`detectModelConfig(dir, 1) != null` for a folder named `archive`). (deep review) Only these forms remain: `archive` names the model also when the folder has another name (`unpacked/`, a staging root); the one-argument forms, which only tests called, are gone.

**`isMultilingualWhisper(config)`**: false without a Whisper encoder. The encoder's metadata `is_multilingual` decides ("1" yes, "0" no), read with `OnnxMetadata`. Without it, the names decide: not multilingual if the encoder's file name contains `.en-` or its folder's name ends with `.en`.

**Scan cache.** `availableModels(ctx)` (folder names under `files/models/` holding a recognisable model, sorted by name) and `whisperTranslators(ctx)` (the multilingual Whisper folders among them, those whose name contains "small" first, otherwise in name order) come from one scan. The scan is redone only when the list of folder names or one of their modification times changes; otherwise the cached result is returned without reading the folders. The cache is a single volatile value, safe from any thread.

**`modelsDir(ctx)`** = `files/models`. **`DEFAULT_THREADS`** = the core count clamped to 1–4 (the fallback for an install that never stored `num_threads`). **`defaultThreadsForInstall(cores)`** kept: half the cores, at least 1, at most 4.

**The transcriber** (not thread-safe; the service serializes every call on the model thread under `transcriberLock`, and never releases during a transcribe):
- `usesLanguage`: a Whisper, SenseVoice, Canary or Qwen3-ASR model. Its audio is cut with `WhisperChunks` (pieces of at most 7 s, for Canary 12 s, for Qwen3-ASR 20 s), and it is loaded again when the language changes.
- `canTranslateToEnglish`: `isMultilingualWhisper(config)`, computed once, on first use.
- **`transcribe(samples, sampleRate = Audio.SAMPLE_RATE, translateToEnglish = false): String`**, blocking:
  1. If `translateToEnglish` and the model can: switch the recognizer to `task = "translate"` with `setConfig` (no reload). (review round 1) The switch is inside the `try` of step 5, so a switch that throws half-way is switched back too.
  2. Whisper: `WhisperChunks.pieces(samples, sampleRate)`. Other models: the whole recording as one piece.
  3. One piece covering all samples: decode the array as is, without copying. Several: log "Whisper: <seconds>s of audio in <n> pieces", decode each piece's copy, join with `LiveSegmenter.joinParts`.
  4. **Decode:** create a stream, accept the waveform, decode, read the text, trim it; the stream is released in a `finally`.
  5. In a `finally`: if the task was switched, set the original config back, also when decoding threw, so the next dictation transcribes.
- **`release()`**: frees the native recognizer (several hundred MB for Parakeet Ultra).

### Threads and locks

| Work | Thread | Locks |
|---|---|---|
| `DownloadService.start` (space check, reserve, select, start), rows, `cancel`, `cancelAll`, `stopAll`, `onStartCommand`, `download` (starts the thread), listeners, notification | main | the registry lock, briefly; never while doing I/O or calling OkHttp |
| fetch, hash, retry waits, extract, install, sync, the end-of-download files | `Budgie:download` (one per model) | the registry lock only to register the call and for the end block |
| `pruneInstalled` | a background thread from `BudgieApp`, `MainActivity` and `SetupWizardActivity` (review round 1) | the registry lock per leftover and per marker write, for checks and a rename |
| `delete`, `discardPartial` | the screen's worker thread | the registry lock for a check and a rename only |
| `LocalTranscriber.create`, `transcribe`, `release` | `Budgie:model` | the service's `transcriberLock` (PR 9) |
| `availableModels`, `whisperTranslators`, `isInstalled` | any | none |

Rules:
- **Nothing blocks the main thread:** the registry lock is held only for map updates, renames and a few file checks; OkHttp's `cancel` is called outside it; no file is deleted under it except the rare in-place fallback when a rename into the trash fails (review round 1).
- **No exception escapes a download thread.** Everything is caught and turned into the end result; a listener that throws is logged.
- **The pending-selection write happens before the events**, and the end bookkeeping is one locked block.

### Logging

Logged: model names, archives, URLs (public, no keys), sizes, offsets, response codes, retry counts, failure kinds, exception classes and messages, skipped tar entry names. Never anything from a dictation. The service and the downloader already log nothing else, and this stays so.

### Space needed

`requiredBytes(model, presentBytes)`:
- loose files: the sum of the file sizes − `presentBytes` + `SPACE_MARGIN_BYTES`;
- archive: the archive's size − `presentBytes` + `sizeMb × 1 000 000` (the archive and its unpacked tree exist together until the install) + `SPACE_MARGIN_BYTES`.

`presentBytes` is what the staging root already holds for this model's files: each finished file's size, plus each `.part` file's length capped at its file's size. `SPACE_MARGIN_BYTES = 50 000 000`, so a download never fills the phone to the last byte.

### Error messages (§4.2)

A download that fails ends with a `DownloadFailure`. `DownloadFailure.of(throwable)` classifies an exception:

| Kind | From |
|---|---|
| `NoSpace(neededBytes, freeBytes)` | the space check |
| `DiskFull` | an `IOException` whose message or cause says `ENOSPC` or "No space left on device" ((review round 1): only an `IOException`'s message counts, also in the cause chain) |
| `Offline` | `UnknownHostException`, `ConnectException`, `NoRouteToHostException` |
| `ConnectionLost` | `SocketTimeoutException`, `SocketException`, `EOFException`, `SSLException`, OkHttp's "unexpected end of stream", a body shorter than the file; (review round 1) OkHttp's HTTP/2 `StreamResetException` and `ConnectionShutdownException` ((review round 2) matched by type with `is`: R8 renames the classes in release builds, so a name match never fires there), and any `IOException` while a body is read |
| `Http(code)` | a response the fetch can't use |
| `Damaged` | a hash or size mismatch, an unusable range, a bz2 or tar format error, path traversal |
| `InstallFailed` | no usable model in the folder, a failed rename |
| `CantStart` | Android refused the foreground service |
| `TimeLimit` | `stopAll` from `onTimeout` |
| `Unknown` | anything else |

A `DownloadException(failure)` carries a kind the code already knows; `DownloadCancelledException` is a cancel, not a failure.

`ErrorMessages.download(failure, kept: Boolean): String` gives the row's and the toast's text: a base sentence plus a suffix. `kept` is true when the partial data stays on the phone (D1 (b)).

| Kind | Base | Suffix |
|---|---|---|
| `NoSpace` | "Not enough storage: N MB needed, M MB free." (N rounded up, M down, decimal MB) | none |
| `DiskFull` | "Storage is full." | A |
| `Offline` | "No connection." | A |
| `ConnectionLost` | "The connection was lost." | A |
| `Http` 404, 410 | "The model file isn't on the server (HTTP 404)." | none |
| `Http` 401, 403 | "The server refused the download (HTTP 403)." | none |
| `Http` 429 | "The server is busy." | B |
| `Http` 500–599 | "The server had a problem (HTTP 503)." | B |
| `Http` other | "Download failed (HTTP 418)." | A |
| `Damaged` | "The download was damaged." | " Try again." |
| `InstallFailed` | "Couldn't install the model." | " Try again." |
| `CantStart` | "Downloads can't start right now. Try again later." | none (today's text) |
| `TimeLimit` | "Android's daily time for downloads is used up." | B |
| `Unknown` | "Download failed." | A |

Suffix A: " Tap to continue." when `kept`, else " Try again.". Suffix B: " Tap to continue later." when `kept`, else " Try again later.". The status code in a message is the real one. No raw exception text, path or URL ever reaches the user.

## What changes (by review §)

- **§4.1 / §6.6, a refused start.** `selectWhenDone` moves into `DownloadService.start`, before the service starts; `refuseStart` clears it, records the error and tells the listeners, from both refusal points (`startForegroundService` and `startForeground`). The row no longer stays at "Downloading 0%", and the assistant no longer shows a model as picked that isn't downloading.
- **§4.2, errors, space, size.** Short messages from `ErrorMessages.download`; the space check before reserving and again on the download thread; a body is never written past its file's size, and a 200 with the wrong length is refused before anything is written.
- **§4.3, two different rows.** One logic for both screens (`modelRowState`, `ModelRowBinder`): the assistant shows the last error and the shared strings, and a tap on a downloading model picks it in both screens, while ✕ cancels in both.
- **§4.4, deletes under the lock.** No file is deleted while the registry lock is held: leftovers and deleted models are renamed into the trash under the lock and deleted outside it.
- **§4.5, the end outside the lock.** The end of a download is one locked block (running set, marks, call, result, last error, pending selection).
- **§4.6, a delete that isn't atomic.** A delete renames the folder into the trash first; a failed rename deletes the marker first.
- **§4.7, nothing synced.** Every downloaded and extracted file is synced before it is renamed or closed, the marker is synced, and the models directory is synced after the move.
- **§4.8, tar entries.** Links and special entries are skipped; cancel is checked inside an entry, per 64 KiB.
- **§4.9, `cacheDir`.** The archive downloads into the staging root under `files/`, which Android doesn't clear. Old archives in `cacheDir` are deleted by `pruneInstalled`.
- **§4.10, a crash after a refused `startForeground`.** The refusal path records the refusal, shows the toast, and calls `stopSelf(startId)` only when nothing else runs, as today. Whether Android still raises "did not then call startForeground" after `startForeground` itself threw can only be seen on a device: it is the first item of the phone checklist. If that test crashes, the fix goes back to the implementation agent before the pull request.
- **§6.7 (the download half).** Progress events are coalesced per model and reach the main thread directly; the rows update one progress bar per event; the notification is re-posted only when its summary changed.
- **Test gaps (§4):** `pruneInstalled`, cancel before the thread starts, delete refused during a download, older installs without the marker, a non-2xx response, a body of the wrong size, and the refused start all get tests.

New, beyond the review:
- **Resume with `Range`** within a download (automatic retries), and across stops if D1 (b) is chosen.
- **`.part` files**, so a finished file is known to be verified without hashing it again.
- **The marker added to old installs** by `pruneInstalled`.
- **Events on the main thread.**

## Decision (made)

Decided on 2026-12-21: **(b)**.

**D1. What happens to the data of a download that stops without finishing.**

Both options resume automatically within a download: a dropped connection is retried up to three times with `Range`, from the byte where it stopped, and the hash continues without reading anything again. They differ in what happens when the download ends without success: an error after those retries, Android's daily limit (`onTimeout`), Budgie being killed, or the phone restarting. A cancel always deletes everything.

- **(a) Delete it, as today.** Every unsuccessful end leaves nothing on disk, and the next tap starts from 0.
  - No hidden storage use.
  - But a 650 MB Parakeet download that loses the connection for a minute, or hits Android's daily limit at 90%, starts over.
- **(b) Keep it for 7 days (recommended).** The `.part` and finished files stay in the staging root. The row says "Paused at 45%. Tap to continue." (or the error with "Tap to continue."), and a tap continues from there after re-hashing the part once (about a second per 500 MB).
  - Downloads on mobile data or a weak connection finish, and Android's daily limit pauses instead of throwing the work away.
  - The cost: up to the size of the model stays on the phone while paused. It is visible on the row, a delete button there discards it, and `pruneInstalled` removes it after 7 days without activity or once the model is installed.
  - A part that was resumed and then fails its hash is downloaded once more from 0 (a power cut can leave unwritten bytes in a part), so a damaged part costs one extra download at worst.

Either way, the space check counts the bytes already present, and the messages follow the `kept` rule above.

## Lessons kept (decisions made since the fork, with their reasons)

- **Pinned files.** Every file and archive is checked against a pinned SHA-256, and Hugging Face URLs are pinned to a commit, so a changed upstream file is refused, never installed (1.4.0; the Parakeet 110M archive since 1.4.3).
- **Loose int8 files from Hugging Face** where a mirror exists: decoding bz2 on the phone is slow, and the archives carry full-precision copies that are thrown away.
- **Staging, then one rename.** A model is assembled outside `models/` and moved in with its marker, so `models/<archive>` is complete or absent. A model folder without the marker was interrupted, unless its files are detectable (installs older than the marker).
- **Prune what the recognizer doesn't load** (Whisper Base 433 → 161 MB), by canonical path, keeping the marker; also for older installs.
- **Leftovers of killed downloads are cleaned up** the next time the main screen opens (1.6.0); never one that is running or reserved.
- **Reserve before the service starts**, so the row shows the download at once and a quick second tap can't start a second download (JagerSprinkles).
- **One notification for all downloads** (`summarizeDownloads`).
- **The wake lock is renewed** while progress comes in, at most once a minute, for an hour each time: a single one-hour lock ran out during several large downloads on a slow connection.
- **Android 15+'s daily `dataSync` limit:** `onTimeout` stops cleanly, and a refused `startForeground` or `startForegroundService` is caught (uncaught it ended the process and the accessibility service with it), dropping only that start's reservation, never downloads already running (1.12.x).
- **Listeners are guarded:** one that throws once failed a download or, for the final state, ended the process.
- **Select when done, wherever:** a model downloaded to be used is selected by the downloader before the listeners hear of it, so it loads with every screen closed, and `DownloadService` reloads it. Only the latest request counts; picking an installed model drops it.
- **The last error stays on the row** until that model's next download (the screen may be closed when it fails).
- **Cancel stops a stalled read at once** (the registered OkHttp call) and leaves nothing behind; a cancel before the thread starts is honoured.
- **Path traversal guard,** including a sibling folder with the same prefix; the bz2 reader's constructor reads the header and can throw, so the file stream is closed on its own.
- **Catalog models are configured by family,** without reading their files; other folders must match a known layout exactly and their `model_type` must agree. Paraformer, zipformer and Moonshine v2 are refused instead of loaded wrongly (1.6.0). `.ort` files are never picked, since `OnnxMetadata` reads ONNX protobuf only.
- **`is_multilingual` from the encoder** decides whether a Whisper can translate; names only when it is missing, so an English-only Whisper copied in with plain names isn't offered (1.12.0).
- **Whisper's language "" (detect), never sherpa-onnx's default "en"**, `task = "transcribe"`, `tailPaddings = 2000`.
- **Whisper's 7 s pieces** (`WhisperChunks`, kept): Whisper Base drops later sentences in longer windows, and sherpa-onnx drops audio after 30 s. The 7 s length is deliberate. Silent pieces are skipped; the pieces are joined with `joinParts`.
- **Translation is switched per call** with `setConfig` and switched back in a `finally`, without reloading (1.4.8: a failed translation once left Whisper translating).
- **The scan is cached** by folder names and modification times (it once took a while on the main thread); translators are listed larger first.
- **`create` catches `Exception` only;** the service's `loadSelectedModel` handles an `Error` and unpins. A failed load isn't retried with the same settings until the next dictation (`failedLoad`, PR 9's, unchanged).
- **CPU pinning** (`CpuPin`, kept): the service pins the model thread around `create` and each decode; `LocalTranscriber` itself never pins.
- **Thread defaults:** a fresh install stores half the cores (1–4); an install that never stored a count falls back to `DEFAULT_THREADS` (cores, 1–4).

## Performance

Downloads and loading affect speed, battery and storage:
- **One pass to hash.** The hash is updated as each chunk is written, as today; a resume within a process continues the same digest, and a finished file isn't hashed again (`.part` → name). Only a resume after a process restart (D1 (b)) reads the part once.
- **Resuming saves the data already fetched**, up to 650 MB on a dropped connection.
- **64 KiB chunks** instead of 16 KiB: a quarter of the read, write and progress calls.
- **No deletes under the lock** (§4.4): the main thread never waits for a recursive delete of hundreds of MB.
- **Progress costs one view update per model per main-thread turn** (§6.7): coalesced events, one row updated, no `isInstalled` and no `refresh()` for progress, the notification re-posted only when it changed. Today the assistant refreshes its whole page per percent.
- **`isInstalled` is one file check** for every install once `pruneInstalled` has given older installs a marker.
- **Extraction** checks for a cancel per chunk at no measurable cost, and syncs each file once.
- **Model load and decode are unchanged:** the same config, the same `WhisperChunks` pieces, a decode without copying when there is one piece, the stream freed after each decode.

## Interface for the tests

These have no Android types unless noted, so JVM tests cover them. `android.util.Log` is a no-op in tests. Names are a proposal; the implementation agent may refine them, but the tests must keep passing. All are in `io.github.oorgalorg.budgie`; `internal` unless the screens or the service need more.

**Catalog** (`ModelCatalog.kt`):
```kotlin
data class ModelFile(val name: String, val size: Long, val sha256: String)
sealed interface ModelSource {
    data class Files(val baseUrl: String, val files: List<ModelFile>) : ModelSource
    data class Archive(val url: String, val size: Long, val sha256: String) : ModelSource
}
enum class ModelFamily { NEMO_CTC, NEMO_TRANSDUCER, WHISPER, MOONSHINE, SENSE_VOICE }
enum class Accuracy(val word: String) { EXCELLENT, GOOD, FAIR, BASIC }
data class Model(
    val name: String, val archive: String, val sizeMb: Int, val accuracy: Accuracy, val languages: String,
    val family: ModelFamily, val source: ModelSource, val legacy: Boolean = false,
)
data class RemoteFile(val url: String, val fileName: String, val size: Long, val sha256: String)
val Model.downloads: List<RemoteFile>
val MODEL_CATALOG: List<Model>
```

**Fetch** (`ModelFetch.kt`):
```kotlin
interface RangeFetcher {
    /** GET [url], from byte [from] when > 0. [onCall] receives a cancel action before any blocking read. */
    fun open(url: String, from: Long, onCall: (cancel: () -> Unit) -> Unit): FetchResponse
}
class FetchResponse(val code: Int, val contentRange: String?, val contentLength: Long, val body: java.io.InputStream) : java.io.Closeable
class OkHttpFetcher(client: okhttp3.OkHttpClient = Http.client) : RangeFetcher   // not unit-tested

data class ContentRange(val first: Long, val last: Long, val total: Long?)   // total null for "*"
fun parseContentRange(header: String?): ContentRange?                        // "bytes a-b/t"; null if malformed, if a > b, or for "bytes */t" (tests prep)
fun startOffset(partLength: Long, size: Long): Long                          // partLength if ≤ size, else 0
sealed interface ResponsePlan {
    object Append : ResponsePlan; object Restart : ResponsePlan
    object Refetch : ResponsePlan   // (tests prep) an unusable 206 or a 416: ask again from 0. (deep review) No Complete: a full part is verified before any request
    data class Fail(val failure: DownloadFailure) : ResponsePlan
}
fun planResponse(from: Long, size: Long, code: Int, contentRange: String?, contentLength: Long): ResponsePlan

class Sha256Counter {
    val count: Long
    fun update(bytes: ByteArray, offset: Int, length: Int)
    fun hex(): String            // lowercase; doesn't end the counter
    fun reset()
    internal fun fillFrom(file: java.io.File, length: Long, isCancelled: () -> Boolean)   // (deep review) primedFrom is gone; this primes in place
}

open class DownloadControl {                       // (tests prep) open, so tests can skip the waits
    fun cancel(); fun stop(failure: DownloadFailure)  // both call the registered cancel action outside any lock
    val isCancelled: Boolean; val stopFailure: DownloadFailure?
    /** (tests prep) The current request's cancel action; called at once if already cancelled or stopped. */
    fun register(cancelCall: () -> Unit)
    /** Waits [ms] unless cancelled or stopped first; false then. */
    open fun await(ms: Long): Boolean
}
object RetryPolicy {
    const val PROGRESS_RESET_BYTES = 1L shl 20
    /** The wait before retry number [attemptsWithoutProgress] (1-based), or null to give up. */
    fun delayMs(attemptsWithoutProgress: Int): Long?          // 2000, 5000, 15000, then null
    fun retryable(failure: DownloadFailure): Boolean
}

/** Fetch one file into [dir] (as <fileName>.part, then <fileName>). Throws DownloadException or DownloadCancelledException. */
fun fetchFile(
    fetcher: RangeFetcher, file: RemoteFile, dir: java.io.File, counter: Sha256Counter, control: DownloadControl,
    // (deep review) no checkFinished: a finished file is always hashed once before it is trusted
    onBytes: (bytesOfThisFile: Long) -> Unit,
)
```

**Extract, install** (`ModelInstall.kt`). (deep review) `copyWithSha256` is gone (the fetch has its own loop and nothing else called it), and so are the copies of `copyWithSha256`, `extractTarBz2` and `installArchive` on `ModelDownloader`; the download thread installs an archive model through `installArchive`.
```kotlin
fun extractTarBz2(archive: File, outDir: File, checkCancelled: () -> Unit = {})
fun installArchive(staging: File, archive: String, target: File, syncDirectory: (File) -> Unit = ::syncDirectoryBestEffort)
internal fun pruneUnusedFiles(dir: File, archive: String)
const val INSTALLED_MARKER = ".installed"
const val SPACE_MARGIN_BYTES = 50_000_000L
fun requiredBytes(model: Model, presentBytes: Long): Long
fun presentBytes(model: Model, stagingRoot: File): Long
/** What pruneInstalled does with a staging folder: KEEP or TRASH. (deep review) No keepPartials: D1 (b) is decided. */
fun leftoverAction(isCatalogModel: Boolean, installed: Boolean, running: Boolean, newestFileAgeMs: Long): LeftoverAction
enum class LeftoverAction { KEEP, TRASH }                 // (tests prep)
const val PARTIAL_KEEP_MS = 7L * 24 * 60 * 60 * 1000       // (tests prep) D1 (b)'s 7 days
fun syncDirectoryBestEffort(dir: File)                    // (tests prep) DownloadEnv's default syncDirectory
```

**Failures and messages** (`DownloadFailure.kt`, `ErrorMessages.kt`):
```kotlin
sealed interface DownloadFailure {
    data class NoSpace(val neededBytes: Long, val freeBytes: Long) : DownloadFailure
    object DiskFull; object Offline; object ConnectionLost; data class Http(val code: Int)
    object Damaged; object InstallFailed; object CantStart; object TimeLimit; object Unknown
    companion object { fun of(t: Throwable): DownloadFailure }
}
class DownloadException(val failure: DownloadFailure, cause: Throwable? = null) : java.io.IOException(cause)
class DownloadCancelledException : java.io.IOException("Download cancelled")   // kept
fun ErrorMessages.download(failure: DownloadFailure, kept: Boolean): String   // (tests prep) a member of the ErrorMessages object
```

**Registry** (`ModelDownloader`), keeping today's names:
- `reserve(model): Boolean`, `refuseStart(model, failure): Boolean` ((deep review) true when it refused something), `download(env: DownloadEnv, model): Boolean`, `download(ctx, model)` (builds the env), `cancel(model)`, `cancelAll()`, `stopAll(failure)`, `state(model)`, `activeDownloads()`, `activeCount()`, `lastError(model)`, `pausedProgress(model)`, `selectWhenDone(model)`, `pendingSelection()`, `clearPendingSelection()`, `addListener`, `removeListener`, `isInstalled(ctx, model)`, `delete(ctx, model)`, `discardPartial(ctx, model)`, `pruneInstalled(ctx)`, and the root-based forms the context ones call (`isInstalled(filesDir, model)`, `delete(filesDir, model)`, `pruneInstalled(filesDir, cacheDir)`).
- `var callbackExecutor: java.util.concurrent.Executor` (tests set a direct executor).
- `class DownloadEnv(val filesDir: File, val prefs: SharedPreferences, val fetcher: RangeFetcher = OkHttpFetcher(), val freeBytes: (File) -> Long = { it.usableSpace }, val syncDirectory: (File) -> Unit = ::syncDirectoryBestEffort, val newControl: () -> DownloadControl = { DownloadControl() })`. (tests prep) `newControl` gives each download thread its control, so tests can skip the retry waits.
- (tests prep) `prepareStart(filesDir, model, select, freeBytes): StartResult`: steps 1–3 of "Starting a download" without Android (space check with its error and event, reserve, `selectWhenDone`). `DownloadService.start` calls it and starts the service only on `STARTED`. Also `discardPartial(filesDir, model)`, the root-based form.
- `DownloadState` as today: `Downloading(progress: Float)`, `Extracting`, `Done`, `Error(message: String)`, `Cancelled`; (review round 2) plus the event `Paused(progress: Float)`.
- Test-only `internal fun resetForTest()` that clears every map and mark, since the object is global. (deep review) There is no generation counter any more: the end of a download touches the shared maps only while the running set still holds its own entry, which in the app it always does, and which a reset clears. The one other test seam is `beforeInPlaceDelete`, run just before an in-place delete: without it a test can't see the model busy without racing the delete.

**Service helpers** (`DownloadService.kt`): `DownloadNotification(title, percent, indeterminate)`, `summarizeDownloads(active, catalog = MODEL_CATALOG)`, `enum class StartResult { STARTED, ALREADY_RUNNING, NO_SPACE, REFUSED }`.

**Rows** (`ModelRows.kt`):
```kotlin
enum class RowStyle { LIST, SETUP }
data class ModelRowInput(
    val model: Model, val installed: Boolean, val download: DownloadState?, val lastError: String?,
    val paused: Float?, val selected: String?, val pending: String?, val deleting: Boolean, val style: RowStyle,
)
sealed interface RowSubtitle { data class Progress(val percent: Int); object Installing; data class Failed(val message: String); data class Paused(val percent: Int); data class Info(val text: String) }
sealed interface RowProgress { object Hidden; object Indeterminate; data class Percent(val value: Int) }
enum class RowButton { NONE, DOWNLOAD, CANCEL }
enum class RowDelete { NONE, INSTALLED, PARTIAL }
enum class RowTap { NONE, SELECT, PICK, DOWNLOAD }
data class ModelRowState(
    val visible: Boolean, val radioVisible: Boolean, val checked: Boolean, val progress: RowProgress,
    val subtitle: RowSubtitle, val button: RowButton, val buttonDescription: String?, val delete: RowDelete,
    val deleteDescription: String?, val tap: RowTap,
)
fun modelRowState(input: ModelRowInput): ModelRowState
```
`ModelRowBinder` is Android-facing and not unit-tested.

**`LocalTranscriber`**, unchanged signatures: `create(modelDir, numThreads, language = "")`, `detectModelConfig(dir, numThreads, language = "")`, `usedFiles(dir, archive)`, `hasModelFiles(dir, archive)` ((deep review) the archive name is now always given), `isMultilingualWhisper(config)`, `availableModels(ctx)`, `whisperTranslators(ctx)`, `modelsDir(ctx)`, `DEFAULT_THREADS`, `defaultThreadsForInstall(cores)`, and on the instance `transcribe(samples, sampleRate, translateToEnglish)`, `release()`, `isWhisper`, `language`, `canTranslateToEnglish`. The scan's pure core is exposed for tests as `scanModels(modelsDir: File): Pair<List<String>, List<String>>` (models, translators), with the cache around it.

**Fakes the tests use:**
- `FakeFetcher`: a map from URL to bytes, which honours `Range` or not per URL, can cut a body after N bytes (throwing `SocketException` or ending early), can answer a fixed code, a wrong `Content-Range` or a wrong `Content-Length`, and records the `from` of every request.
- Temporary folders for `filesDir` and `cacheDir`; `FakePrefs` (`TestPrefs.kt`) for `model_name`; a direct `callbackExecutor`; a `freeBytes` lambda.

## Tests (JVM)

- **`ModelCatalogTest`:**
  - **Golden file.** The test renders `MODEL_CATALOG` as text and compares it with `app/src/test/resources/model_catalog.txt` (below), line by line. Format, UTF-8, every line ending in `\n`: per model `<archive> | <name> | <sizeMb> MB | <accuracy> | <languages> | <FAMILY> | offered|legacy`, then per entry of `downloads` two spaces and `<url> | <size> | <sha256>`. The file's SHA-256 is `0c67c1c299ca4acfb1e6e1f9f41c69f85228c47dd93ed71444c29d02a799c725` (30 lines).
  - Archives are distinct, start with `sherpa-onnx-`, every `sizeMb` > 0, every model has languages.
  - Every Hugging Face base URL ends in `/resolve/<40 hex>`; every SHA-256 is 64 lowercase hex; every loose-file model has a tokens file; `sizeMb` is within 1 MB of the loose files' sum.
  - The legacy models are Parakeet 0.6B v3, Moonshine Tiny and `sherpa-onnx-whisper-base.en`, last in the list; the offered Whisper models say "99 languages"; Parakeet 0.6B v3 and Ultra say "25 European languages".
  - Catalog folders are detected by family: covered in `LocalTranscriberTest`.
  - The golden file, exactly (copy it byte for byte; a single trailing newline):

```text
sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8 | Parakeet 110M | 132 MB | GOOD | ENGLISH | NEMO_CTC | offered
  https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2 | 104337827 | 17f945007b52ccd8b7200ffc7c5652e9e8e961dfdf479cefcabd06cf5703630b
sherpa-onnx-whisper-base | Whisper Base | 161 MB | BASIC | WHISPER | WHISPER | offered
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-encoder.int8.onnx | 29120534 | 0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-decoder.int8.onnx | 130672026 | 9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt | 816730 | b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126
sherpa-onnx-whisper-small | Whisper Small | 375 MB | FAIR | WHISPER | WHISPER | offered
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/8f3c18b358db4d1f2fc1eae49d75cd20989e4309/small-encoder.int8.onnx | 112442483 | 4cbe7b22fa9026b843b60a68640c747de05bafb1a11b57edc0e66c232d9f33a9
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/8f3c18b358db4d1f2fc1eae49d75cd20989e4309/small-decoder.int8.onnx | 262226114 | acad50b5c782696e91b55914cc5ab4f756f1532f76e22aa6fc615f39fb69a8ee
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/8f3c18b358db4d1f2fc1eae49d75cd20989e4309/small-tokens.txt | 816730 | b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126
sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17 | SenseVoice Small | 240 MB | GOOD | SENSE_VOICE | SENSE_VOICE | offered
  https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/model.int8.onnx | 239233841 | c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51
  https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/tokens.txt | 315894 | f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc
sherpa-onnx-parakeet-ultra-int8 | Parakeet Ultra | 672 MB | EXCELLENT | EUROPEAN | NEMO_TRANSDUCER | offered
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8/resolve/4b0343cafa24552cee726dedd0c36d7aaf97d87d/encoder.int8.onnx | 653312951 | 11c856ea0e80397aeff33bdb14ff80e7adf67d331da1797626a9c57b16aa1250
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8/resolve/4b0343cafa24552cee726dedd0c36d7aaf97d87d/decoder.int8.onnx | 11845274 | 1fab98fe6c12aded87d2da66272cc9e148d0a0044ce3850a12fe56302ec4a922
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8/resolve/4b0343cafa24552cee726dedd0c36d7aaf97d87d/joiner.int8.onnx | 6355277 | 8a71aaccfdba3d451775507a889afd2257d2e754463fd81095a8c8f290f924c2
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8/resolve/4b0343cafa24552cee726dedd0c36d7aaf97d87d/tokens.txt | 93939 | d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d
sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8 | Canary 180M Flash | 207 MB | GOOD | CANARY | CANARY | offered
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8/resolve/9077164e0d3dd1d5353743e89ceaa1d3a770838c/encoder.int8.onnx | 132678643 | 7a75b4e2a5857a6dcc0819503bbe3fad66943db4a3ccf21d3f27c633667d303f
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8/resolve/9077164e0d3dd1d5353743e89ceaa1d3a770838c/decoder.int8.onnx | 74437848 | e41a2ab9c0c2fe81a1e8ade5a45fb02a74bc4db7d1f91b89a54a25e2cf79cba2
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8/resolve/9077164e0d3dd1d5353743e89ceaa1d3a770838c/tokens.txt | 53555 | 2dae6fc7815f9640645e0c765522b278ee0cef49b482d91f6913e334628d3e77
sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25 | Qwen3-ASR 0.6B | 987 MB | GOOD | QWEN | QWEN | offered
  https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a/conv_frontend.onnx | 44148281 | d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e
  https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a/encoder.int8.onnx | 182491662 | 60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9
  https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a/decoder.int8.onnx | 755914231 | 4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771
  https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a/tokenizer/merges.txt | 1671853 | 8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5
  https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a/tokenizer/tokenizer_config.json | 12487 | 4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c
  https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/68818b2313fe77bd06f6a7c5068ff3ef59d02b8a/tokenizer/vocab.json | 2776833 | ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910
sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8 | Parakeet 0.6B v3 | 671 MB | EXCELLENT | EUROPEAN | NEMO_TRANSDUCER | legacy
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/2bda32ec70b097a55adaa07d9a7173915b43cc78/encoder.int8.onnx | 652184281 | acfc2b4456377e15d04f0243af540b7fe7c992f8d898d751cf134c3a55fd2247
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/2bda32ec70b097a55adaa07d9a7173915b43cc78/decoder.int8.onnx | 11845275 | 179e50c43d1a9de79c8a24149a2f9bac6eb5981823f2a2ed88d655b24248db4e
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/2bda32ec70b097a55adaa07d9a7173915b43cc78/joiner.int8.onnx | 6355277 | 3164c13fc2821009440d20fcb5fdc78bff28b4db2f8d0f0b329101719c0948b3
  https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/2bda32ec70b097a55adaa07d9a7173915b43cc78/tokens.txt | 93939 | d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d
sherpa-onnx-moonshine-tiny-en-int8 | Moonshine Tiny | 124 MB | FAIR | ENGLISH | MOONSHINE | legacy
  https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e/preprocess.onnx | 6800738 | f33addce61a143460fe753b5ee5b7db255e5140b5b779c065b94f6c83ff0bf4e
  https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e/encode.int8.onnx | 18249187 | 8774dfba578de027ec6595c2c654a0836434489bc963a0db124a7f181f571acb
  https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e/uncached_decode.int8.onnx | 53216096 | 216737000dd5881a17aa043f6bbd286add33e4c3b0ae257153e2ec15438bdc41
  https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e/cached_decode.int8.onnx | 45264830 | 2aff28bba6a03d8dcf5c9feac45462629bae37317442299f28115ad09da773f6
  https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e/tokens.txt | 436688 | 1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea
sherpa-onnx-whisper-base.en | Whisper Base (English, older) | 161 MB | BASIC | ENGLISH | WHISPER | legacy
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base.en/resolve/59eea950fc76df2453efb57e6c0fd334548e8ffe/base.en-encoder.int8.onnx | 29120534 | ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base.en/resolve/59eea950fc76df2453efb57e6c0fd334548e8ffe/base.en-decoder.int8.onnx | 130669978 | f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41
  https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base.en/resolve/59eea950fc76df2453efb57e6c0fd334548e8ffe/base.en-tokens.txt | 835554 | 306cd27f03c1a714eca7108e03d66b7dc042abe8c258b44c199a7ed9838dd930
```

- **`ModelFetchTest`** (fake fetcher, temporary folder):
  - a fresh fetch writes the file, renames `.part`, and the counter's hex is the file's SHA-256;
  - a cut body is retried with `Range: bytes=<n>-` from exactly the byte written, and the file is right;
  - the counter is not primed again on an in-process retry (it reads no file), and is primed from the part when it starts at 0 with a part present;
  - a server that ignores `Range` (200) restarts from 0, with the part truncated and the result right;
  - 206 with another start or total restarts once, a second time is `Damaged`;
  - a part of full size is verified without a request; 416 restarts ((deep review) the 416-with-a-full-part case is gone with `Complete`);
  - (deep review) a finished file is hashed before it is trusted: a wrong one is fetched again, a right one needs no request;
  - a 200 whose `Content-Length` isn't the size writes nothing and is `Damaged`;
  - a body longer than the size stops at the size and is `Damaged`;
  - a body that ends early without an error resumes;
  - a hash mismatch on a fresh fetch is `Damaged` and deletes the part; on a resumed fetch it restarts once from 0;
  - 404 is `Http(404)` with no retry; 503 is retried with the delays 2 s, 5 s, 15 s and then fails (a `DownloadControl` whose `await` records the delays and returns at once);
  - an attempt that wrote 1 MiB resets the retry count;
  - a cancel during a body or a wait ends with `DownloadCancelledException`; the registered cancel action is called;
  - `parseContentRange`, `startOffset`, `planResponse`: every row of "Response";
  - `Sha256Counter`: "abc" gives `ba7816bf…15ad`, split updates give the same hex, a counter filled from a file (`fillFrom`, (deep review) instead of `primedFrom`) equals the counter that wrote those bytes.
- **`ModelInstallTest`:**
  - (deep review) the `copyWithSha256` cases are gone with the function;
  - `extractTarBz2`: nested files; traversal (`../evil.txt`) and the sibling prefix (`../out-evil/x.txt`) throw `IllegalArgumentException`; a cancel after the first entry leaves the second unwritten; a cancel inside a large entry (several chunks) stops it before its end; a symbolic link, a hard link and a FIFO entry are skipped (no file for them, the other entries are there); a file that isn't bz2 is `Damaged` through `DownloadFailure.of`;
  - `installArchive`: installs `./<archive>/…` atomically with the marker; refuses a folder without a usable model and leaves the target absent; replaces a broken old target (moved to the trash);
  - `pruneUnusedFiles` keeps only what the recognizer loads and the marker (the Whisper `base.en` case with `test_wavs/`);
  - `requiredBytes` and `presentBytes` for both kinds, with parts longer than their file capped;
  - `leftoverAction` for each case ((deep review) without `keepPartials`).
- **`ModelDownloaderTest`** (the object, through `DownloadEnv` with a fake fetcher and a direct executor; `resetForTest` between cases):
  - a whole loose-file download: events `Downloading` (whole percents only, increasing), `Done`; the folder has the files and the marker; the staging root is gone;
  - a whole archive download (a small tar.bz2 served by the fake): `Extracting` then `Done`; nothing in `cacheDir`;
  - a download whose second file fails: `Error` with the message, `lastError` set; with D1 (b) the first file and the `.part` stay and `pausedProgress` is set, and the next download fetches only the rest (the fake records the requests);
  - cancel during a download and cancel before the thread starts: `Cancelled`, nothing on disk, the pending selection for it dropped;
  - only the latest `selectWhenDone` takes the selection, once; picking an installed model drops it; `Done` writes `model_name` before the event (the listener reads the pref);
  - `reserve` refuses a second reservation until it is cancelled; the reservation shows as `Downloading(0f)`;
  - `refuseStart`: drops only that reservation (another running one stays), clears a pending selection naming it and keeps one naming another, sets the last error, sends `Error`;
  - the space check refuses with `NoSpace` and reserves nothing; (deep review) both checks (`prepareStart` and the download thread) count what other running downloads still have to fetch;
  - (deep review) a refusal after `stopAll` already ended the reservation changes nothing: the first error stays and no second event is posted;
  - `delete` is refused while running; otherwise the folder is gone and `isInstalled` is false at once; a failed rename deletes the marker first (simulated with a read-only parent where the platform allows, else through a seam);
  - `isInstalled` accepts a folder without the marker whose files are detectable; `pruneInstalled` then adds the marker;
  - `pruneInstalled` prunes installed models, trashes leftovers that aren't running, keeps a running one's staging folder, deletes old `cacheDir` archives, empties the trash;
  - a listener that throws doesn't stop the others or the download;
  - coalescing: with a queuing executor, many progress updates before it runs give one event with the latest value; a state change is never dropped.
- **`DownloadServiceTest`:** `summarizeDownloads` (empty, one downloading, one extracting, two downloading, one of each, two extracting; today's cases). (deep review) The `cancelRefusedForegroundStart` case is gone with the helper; `ModelDownloaderTest`'s `refuseStart` case covers the same.
- **`DownloadFailureTest`:** `of` for each row of the table; `ErrorMessages.download` for every kind with `kept` true and false, the status code in the text, MB rounding.
- **`ModelRowsTest`:** every row of the `modelRowState` table in both styles: legacy visibility, radio and checked rules (pending wins in `SETUP`), progress percent clamping, each subtitle, the button and its description, delete visibility (not while running or deleting), and each tap.
- **`LocalTranscriberTest`:** Budgie's cases stay (catalog folders by family, refused look-alikes, `.ort`, `is_multilingual`, no tokens, thread defaults, Whisper language and task). The inherited cases are rewritten: prefixed Whisper archive names (encoder, decoder, tokens, thread count), and transducer, CTC and Moonshine detection with each Moonshine part checked. New: `tailPaddings` is 2000; `usedFiles` lists exactly the loaded files; `scanModels` lists recognisable folders in name order and puts "small" translators first.

## Integration test (`make integration-test`)

`LocalTranscriberIntegrationTest` is rewritten whole. It keeps every case it has after PR 3, with the same assertions:
1. every catalog model (all seven, the legacy one included) loads and transcribes the English WAV, with both sentences ("your country" at least twice);
2. with `WAV_DE`, every multilingual model transcribes German as German ("Ende" and "zwei"), Whisper with "" and with "de";
3. with `WAV_DE`, each offered Whisper translates into English ("sausage" or "end", no "Wurst") and then transcribes German again without reloading ("Ende" and "zwei");
4. Whisper models present transcribe about 70 s (the English WAV repeated with 1 s pauses) with at most two "your country" missing;
5. the live segmenter case (PR 3's API): at least two parts before the end, at least three parts, six "your country", no doubled word at a join;
6. the silence trimmer case (PR 3's API) with the first catalog model;
7. PR 3's three VAD cases (positions after `reset`, a trailing partial window, `release` twice).

The WAV reader and the resampler are rewritten as a small test helper.

**New, optional (8): a real download with an interruption.** With `BUDGIE_TEST_DOWNLOAD=1` (`make integration-test … DOWNLOAD=1`, a one-line Makefile change), the engine downloads Moonshine Tiny (Hugging Face) and Parakeet 110M (GitHub archive) into a temporary folder with `OkHttpFetcher`, cuts each connection once in the middle of its largest file, resumes, installs, then loads and transcribes the English WAV. It is the only check of `Range` against the real servers. It needs the network (about 230 MB).

**After the rewrite, run** `make integration-test MODELS=… WAV=… WAV_DE=…` with all seven catalog models, and once with `DOWNLOAD=1`. JVM tests can't catch a JNI mismatch in `LocalTranscriber`.

## Implementation notes (tests prep)

Written while preparing the tests and stubs; for the implementation agent.

**What the stubs leave.** Every body in Scope is `TODO("PR 4")`; signatures follow "Interface for the tests" with the (tests prep) changes above. Already written and final:
- `ModelCatalog.kt`'s data (`MODEL_CATALOG`, in a named-argument layout that the script counts as new); only `Model.downloads` is a stub. `ModelCatalogTest` and the golden file pin it.
- `DownloadFailure`'s kinds, `DownloadException`, `DownloadCancelledException`, `FetchResponse`, `RetryPolicy.PROGRESS_RESET_BYTES`, the constants in `ModelInstall.kt`, the row types in `ModelRows.kt`, `DownloadState`, `DownloadEnv`, `DownloadNotification`, `StartResult`.
- In `LocalTranscriber.kt`: `detectFamily`, `pick`, `PART_PATTERNS`, `TOKENS` and `defaultThreadsForInstall`, verbatim. `DEFAULT_THREADS` is a stub because its old line is inherited, so `PrefsTest`'s thread-default case fails with `TODO("PR 4")` until it is written.
- Outside Scope, only what compiling needed: `ErrorMessages.download` (a stub member); in `MainActivity`, `buildModelRow` is a stub and `ModelRowViews`, `modelRows`, `modelSummary`, `onModelAction`, `onDownloadState`, `refreshCard`, `downloadListener` and its add/remove calls are gone; in `SetupWizardActivity`, `modelOption` is a stub and `downloadListener` and its add/remove calls are gone. `ModelRowBinder`'s shape (`Views`, `bind`, `update`, `resume`, `pause`) is a proposal; change it if the screens need something else. `DownloadService`'s overrides and `OkHttpFetcher.open` are stubs without unit tests: check them on a phone and with the integration test's case 8.

**Test helpers.** `FakeFetcher.kt` holds `FakeFetcher` (scripted `Reply`s per URL, then `always`, then a normal answer; `requests` records `(url, from)`; a stalled body waits for the request's cancel action and then throws `IOException("Canceled")`, as a cancelled OkHttp call does), `InstantControl` (a `DownloadControl` whose `await` records the wait and returns at once), `testBytes` and `sha256Hex`. `TestAudio.kt` is the integration test's WAV reader and resampler.

**Points the tests pin that the text above leaves open:**
- A fetch must not read the body of a response it refuses (`Fail`, `Refetch`): nothing is written for a 200 with the wrong length.
- `fetchFile` primes the counter in place (`counter.count != from` means read the part through it); `Sha256Counter.primedFrom` is the same for a new counter ((deep review) gone: its one caller fills a new counter in place). A part already of full size is verified without a request, and counts as "more than one response" for the once-more-from-0 rule, since it came from an earlier attempt.
- A stop ends the fetch with `DownloadException(stopFailure)` and keeps the part; a cancel with `DownloadCancelledException`. After any exception, check the control's marks first, since a cancelled call's own `IOException` must not be classified.
- `installArchive` must know the family from the archive name even when it installs from `unpacked/` itself (an archive without a top folder): the folder's own name is then `unpacked`, so `hasModelFiles(folder)` alone would read the files and refuse a catalog model. The same applies to pruning before the rename. An internal overload that takes the archive name works. (deep review) Only that form is left.
- The trash is `files/model-trash/` (the sibling of `files/models/`), for `installArchive`'s old target too. `delete`'s fallback is tested by putting a regular file where `files/model-trash` would be; the marker-first order is not observable from a JVM test without a seam.
- With a queuing `callbackExecutor`, a progress event is posted once and reads the latest progress when it runs; one that runs after the model left the running set is dropped. `download` itself posts `Cancelled` for a cancel that came before the thread started.
- `pruneInstalled` records the paused fraction of each folder it keeps (finished files plus parts capped at their size, over the sum of the model's sizes).
- `ModelRowsTest` uses `floor` for percents (0.256 → 25), and an installed model never shows its last error.

**The identical-line pitfall.** `git blame -C` gives a new line to the old commit whenever the same text was in the old file, also in a new file. Lines such as `companion object {`, `} catch (e: Exception) {`, `try {`, the old constructor's `class LocalTranscriber private constructor(` on its own line, or the old `Log` texts are likely matches. The stubs name their companions (`Loader`, `Priming` ((deep review) gone), `Classify`, `Starter`) and write the constructor on one line for this reason. Run `scripts/inherited_lines.py` after a throwaway commit and reword what it flags.

**Integration test.** Case 8 (`BUDGIE_TEST_DOWNLOAD=1`) is written, and the Makefile's `DOWNLOAD=1` switch passes `BUDGIE_TEST_DOWNLOAD=1`; (review round 1) only the value 1 does, so `DOWNLOAD=0` leaves the case skipped. Cases 5 to 7 use PR 3's API as it stands in the stubs (`SileroDetector.load`, `LiveSegmenter(detector) { … }`, `SilenceTrimmer.trim(detector, samples)`); if PR 3 changes those names, adjust them.

## Review round 1: changes and departures

Every behaviour change from the first review, also marked "(review round 1)" where its rule lives above:

- **Departures from the first draft, kept:** "already running" is checked before the space check in `prepareStart`; the service toasts `Error` and `Cancelled` only for downloads it started itself; `stopAll` also ends reservations whose thread never started (through `refuseStart`).
- **Paused downloads show after a restart:** the cleanup runs at process start (`BudgieApp`) and when either screen opens, and the screens refresh their rows when it is done.
- **7 days from the last attempt:** each download attempt sets the staging root's modification time; the cleanup trashes a folder once its newest time is 7 days old.
- **Rows:** an end event recomputes every row (the assistant's radios follow the pending selection).
- **Failures:** an `IOException` while a body is read, and OkHttp's HTTP/2 reset and shutdown exceptions, are `ConnectionLost`; `DiskFull` comes only from an `IOException`'s message.
- **Retries:** progress is getting 1 MiB past the furthest point of earlier attempts, so restarts from 0 that don't get further end after three retries.
- **Damaged:** only the damaged part (or, while extracting, the archive and `unpacked/`) is deleted; the verified files stay, and the row then shows the error, with the paused fraction after a restart.
- **Continuing a download:** finished files kept from earlier are hashed once before they are trusted.
- **The end of a download:** result, selection write, event, then the file delete; a minimal end if the end throws; a `Thread.start` that throws ends the reservation with an error.
- **`download` without a reservation** starts nothing and returns false.
- **A reservation cancelled with ✕** ends as `Cancelled` when its start is refused or `stopAll` runs.
- **Fallback deletes in place** (a rename into the trash that fails) happen under the registry lock, after checking the model isn't running; installing fails instead of deleting an old target in place. (Both changed in review round 2, below.)
- **Cleanup:** leftovers are decided under the lock from what is on disk then; the marker of an older install is checked and written under the lock; each step is caught on its own.
- **Empty staging roots:** the thread checks space before it creates the root, and a root that holds nothing is trashed at the end.
- **Service:** `stopping` after `onTimeout` stops notification updates; notification ID 1 is also cancelled when nothing runs and in `onDestroy`; the refused-start toast is long.
- **Events:** listeners are guarded against any `Throwable`; `callbackExecutor` is `@Volatile`.
- **Install:** the model folder is synced before the marker is written.
- **`LocalTranscriber.transcribe`:** the switch to "translate" is inside the `try` whose `finally` switches back.
- **The main screen's row:** the download button uses the filled tonal icon button style without a tint, and the progress bar is 4 dp high.

## Review round 2: changes

Every behaviour change from the second review, also marked "(review round 2)" where its rule lives above:

- **HTTP/2 failures** are matched by type, not by class name, so they are still `ConnectionLost` in R8-shrunk release builds.
- **Service:** a start whose `download` returns false stops the service when nothing runs, removing the notification and releasing the wake lock.
- **The 7 days** are described as what they are: checked when Budgie starts or its settings open.
- **Paused rows:** the cleanup sends `Paused` for each paused download it records, and both screens run it on every creation.
- **Retries:** the fetch's own starts from 0 reset the furthest point.
- **Fallback deletes in place** run outside the registry lock; the model is in `deleting` meanwhile and counts as busy. An install whose old target can't go to the trash deletes it in place instead of failing.
- **Damaged:** a part is deleted only when its own bytes were found bad; a 200 of the wrong length keeps it.
- **Progress on resume:** the bytes already present are reported before the kept files are hashed.
- **Cleanup threads** catch any `Throwable`.
- **Selection at the end:** the pending selection is taken only after `model_name` is written; the event is posted even if the write throws.

## Review round 3: changes

Also marked "(review round 3)" where the rule lives above:

- **Service:** after a start whose `download` returns false, the model leaves the service's own set only if it wasn't reserved before the call; a reserved one posts its own end event (`Cancelled`, or `Error(CantStart)`), which the listener toasts and which removes it then.
- **`prepareStart`:** the `deleting` check, the reservation and the selection happen in one locked block.
- **`deleting` can't leak:** the cleanup and the end of a download carry out their removals in a `finally`.
- **`isInstalled`** is false while the model is in `deleting`.
- **Events:** `Paused` is described with the other events.
- **Threads:** the discard and the main screen's delete thread catch any `Throwable`, like the cleanup threads.

## Deep review: changes

Also marked "(deep review)" where the rule lives above:

- **Space:** both space checks subtract what the other running downloads still need. (round-2 review) That is `requiredBytes` of each without the margin, so an archive still to unpack counts its unpacked tree; the `NoSpace` message shows the real free space and adds "Other downloads still need N MB of it." when other downloads hold some of it.
- **Marker (round-2 review):** a marker the cleanup can't write (a delete renamed the folder away) is logged and skips only that model; the other models still get their pass.
- **Selection at the end:** the check, the `model_name` write and taking the selection are one locked block, so a pick by hand is never overwritten.
- **Cleanup marker:** written and synced outside the registry lock, checked again under it.
- **Refused start:** `refuseStart` does nothing for a reservation that is already gone, and returns whether it refused; the service toasts only then.
- **Cuts, no behaviour change:** `copyWithSha256`, the `ModelDownloader` copies of `copyWithSha256`/`extractTarBz2`/`installArchive` (the download thread now calls `installArchive`), `cancelReservation`, `modelDir`, the `keepPartials` switch, `ResponsePlan.Complete`, `fetchFile`'s `checkFinished`, `Sha256Counter.primedFrom`, the per-response count of the fetch (one flag now), the test generation counter, `cancelRefusedForegroundStart`, and the one-argument `hasModelFiles`, `usedFiles` and `pruneUnusedFiles`. The review-round notes stay here, not in code comments.

## Phone checklist

These are for the pull request's test APK (Android 15+ where it says so).

1. **Android 15+, a refused start.** Following Android's documentation on foreground service timeouts, enable the time limit for the test app and shorten the `dataSync` limit (`adb shell am compat enable FGS_INTRODUCE_TIME_LIMITS io.github.oorgalorg.budgie.test`, then `adb shell device_config put activity_manager data_sync_fgs_timeout_duration 60000`; check the commands against the current documentation). Start a large download: after a minute the row says "Android's daily time for downloads is used up…", Budgie keeps running, the button still works. Tap the model again: either it continues, or "Downloads can't start right now", with no crash in `adb logcat` (§4.10) and no model shown as picked in the assistant.
2. **Moonshine Tiny on Wi-Fi:** the row's bar and the notification move; at the end "Moonshine Tiny ready", the model is selected and dictation works.
3. **A dropped connection:** start Whisper Small, turn on airplane mode for 10 s, then off: the download continues from where it was, not from 0. Turn airplane mode on for a minute: the row shows "No connection. …".
4. **D1 (b): stop and continue.** Force-stop Budgie (`adb shell am force-stop …`) mid-download, open it: "Paused at N%. Tap to continue."; a tap continues from N%. The delete button on that row discards it.
5. **Cancel** from the row's ✕ and from the notification: the row returns to its download button, and `adb shell run-as io.github.oorgalorg.budgie.test ls files/model-downloads` is empty.
6. **Little space** (or a large model on a nearly full phone): "Not enough storage: … MB needed, … MB free." and nothing starts.
7. **Parakeet 110M (the archive):** downloads, shows "Installing…", installs, transcribes; nothing in `cache/`.
8. **Delete** a selected model: the row updates at once, another installed model is selected, and a dictation right after works.
9. **Setup assistant:** pick model A (downloading), then B, then A again: A is picked; ✕ on A cancels; an error shows on the assistant's row.
10. **Two downloads at once:** one notification ("Downloading 2 models"), both rows move, scrolling stays smooth.
11. **An update from the release app** with models installed: every model still listed and loads.
12. **TalkBack:** the download, cancel and delete buttons read their labels; a row reads its subtitle.

## Out of scope / follow-ups

- **One row view for both screens:** PR 7, on top of `modelRowState`.
- **User-initiated data transfer jobs** (Android 14+, `JobInfo.Builder.setUserInitiated`): meant for downloads the user starts, and not subject to the `dataSync` daily limit. A bigger change of the service; worth considering after this PR.
- **Extraction progress** (today and after: indeterminate "Installing…").
- **Fetching several files of one model in parallel.**
- **Checking an installed model's hashes** at start (only the marker counts).
- **The service's model loading** (`loadSelectedModel`, `failedLoad`, idle release): PR 9.

## Docs

- **CLAUDE.md, "Local models" and the `DownloadService` paragraph:** the file split; the staging layout (`.part`, `unpacked/`, no `cacheDir`); the trash folder; resume with `Range` and the retry policy; D1's choice; the space check; `ErrorMessages.download`; events on the main thread, coalesced; `refuseStart` and `StartResult`; sync before the marker; skipped tar links; `ModelRows.kt`; the integration test's `DOWNLOAD=1`.
- **CHANGELOG:** downloads continue after a dropped connection (and, with D1 (b), after a stop); clear download errors; the space check; the assistant shows download errors and can cancel; a refused download no longer leaves a model picked; deleting a model is instant and safe during a dictation.
- **README, models section:** "Tap a model to download it" stays; add that ✕ cancels and, with D1 (b), that an interrupted download continues.
- **PRIVACY.md:** unchanged hosts. With D1 (b), add that an unfinished download stays on the phone for up to 7 days.

## Checks before review

- Unit tests, Lint, and the debug and release builds.
- `inherited_lines.py` shows zero for the files in Scope and the replaced functions of `MainActivity` and `SetupWizardActivity`. Reword any line it flags, the catalog's included.
- `make integration-test` with all eight models and `WAV_DE`, and once with `DOWNLOAD=1`.
- No new R8 keep rule: nothing new is reached by name.
- The build files don't change (the Makefile's `DOWNLOAD` switch isn't a build file).
