package io.github.oorgalorg.budgie

// What a settings change means for the loaded local model (docs/specs/06-settings-and-prefs.md,
// "The service follows the model settings"). Pure: the service's prefs listener and its model
// thread call these. PR 6 (tests prep): every body is the implementer's.

/** The keys whose change can make the loaded model stale. */
val MODEL_SETTING_KEYS: Set<String> get() = TODO("PR 6")

/** A request to compare the loaded model with the settings; [allowLoad] lets it load one that isn't loaded. */
data class ModelSyncRequest(val allowLoad: Boolean)

/** The request for a change of [key] (null: the prefs were cleared), or null when the key isn't a model setting. */
fun modelSyncRequest(key: String?, useLocal: Boolean, lazyLoad: Boolean): ModelSyncRequest? = TODO("PR 6")

/** Two requests of one main-loop turn as one; null means "no request". */
fun ModelSyncRequest?.merge(other: ModelSyncRequest?): ModelSyncRequest? = TODO("PR 6")

/** What a model was loaded with, or would be loaded with now. */
data class ModelLoadKey(val model: String, val threads: Int, val cluster: String, val language: String)

/** True when [loaded] no longer matches [wanted]; the language counts only for a Whisper model. */
fun needsReload(loaded: ModelLoadKey, loadedIsWhisper: Boolean, wanted: ModelLoadKey): Boolean = TODO("PR 6")

enum class ModelSyncAction { NONE, LOAD, RELOAD, UNLOAD }

/** What the sync does on the model thread; [wanted] is null when no installed model can be loaded. */
fun modelSyncAction(
    useLocal: Boolean,
    loaded: ModelLoadKey?,
    loadedIsWhisper: Boolean,
    wanted: ModelLoadKey?,
    allowLoad: Boolean,
): ModelSyncAction = TODO("PR 6")
