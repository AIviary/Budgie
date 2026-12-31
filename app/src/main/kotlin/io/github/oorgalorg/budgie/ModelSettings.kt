package io.github.oorgalorg.budgie

// What a settings change means for the loaded local model (docs/specs/06-settings-and-prefs.md,
// "The service follows the model settings"). Screens only write prefs; the service's prefs
// listener asks for a sync, and its model thread compares what is loaded with what is wanted.

/** The keys whose change can make the loaded model stale. */
val MODEL_SETTING_KEYS: Set<String> = listOf(
    Prefs.USE_LOCAL, Prefs.MODEL_NAME, Prefs.NUM_THREADS, Prefs.CPU_CLUSTER, Prefs.LANGUAGE, Prefs.LAZY_MODEL_LOAD,
).mapTo(HashSet()) { it.key }

/** A request to compare the loaded model with the settings; [allowLoad] lets it load one that isn't loaded. */
data class ModelSyncRequest(val allowLoad: Boolean)

/**
 * Whether the service loads the [selected] model when it starts. Not when its load ended the
 * process last time ([diedLoading], null when no load did): loading again at every start would
 * end it every time, and the settings live in that process. The next dictation still tries, and
 * another model loads at start as usual.
 */
fun loadsAtStart(useLocal: Boolean, lazyLoad: Boolean, diedLoading: String?, selected: String): Boolean =
    useLocal && !lazyLoad && diedLoading != selected

/**
 * The request for a change of [key] (null: the prefs were cleared), or null when the key isn't a
 * model setting. [useLocal] and [lazyLoad] are the values after the change. Only offline mode
 * without lazy load keeps a model loaded ahead of the first dictation, so only the switches into
 * that state may load; any other change reloads a loaded model at most.
 */
fun modelSyncRequest(key: String?, useLocal: Boolean, lazyLoad: Boolean): ModelSyncRequest? {
    val loadsAhead = useLocal && !lazyLoad
    return when (key) {
        null, Prefs.USE_LOCAL.key, Prefs.LAZY_MODEL_LOAD.key -> ModelSyncRequest(allowLoad = loadsAhead)
        in MODEL_SETTING_KEYS -> ModelSyncRequest(allowLoad = false)
        else -> null
    }
}

/** Two requests of one main-loop turn as one; null means "no request". */
fun ModelSyncRequest?.merge(other: ModelSyncRequest?): ModelSyncRequest? = when {
    this == null -> other
    other == null -> this
    else -> ModelSyncRequest(allowLoad = allowLoad || other.allowLoad)
}

/** What a model was loaded with, or would be loaded with now. */
data class ModelLoadKey(val model: String, val threads: Int, val cluster: String, val language: String)

/**
 * The key for the current settings. The threads are the stored count within [cores]; the cap to a
 * pinned cluster's usable cores is left to the load itself, because those cores depend on the
 * process's cpuset at that moment (Android moves the app between cgroups), which would make an
 * unrelated change, such as the language with a Parakeet model, look like a thread change.
 */
fun modelLoadKey(model: String, storedThreads: Int, cores: Int, cluster: String, language: String): ModelLoadKey =
    ModelLoadKey(model, CpuClusters.cappedThreads(storedThreads, cores, clusterSize = null), cluster, language)

/** True when [loaded] no longer matches [wanted]; the language counts only for a model that uses it (Whisper, SenseVoice). */
fun needsReload(loaded: ModelLoadKey, loadedUsesLanguage: Boolean, wanted: ModelLoadKey): Boolean =
    loaded.model != wanted.model ||
        loaded.threads != wanted.threads ||
        loaded.cluster != wanted.cluster ||
        (loadedUsesLanguage && loaded.language != wanted.language)

enum class ModelSyncAction { NONE, LOAD, RELOAD, UNLOAD }

/** What the sync does on the model thread; [wanted] is null when no installed model can be loaded. */
fun modelSyncAction(
    useLocal: Boolean,
    loaded: ModelLoadKey?,
    loadedUsesLanguage: Boolean,
    wanted: ModelLoadKey?,
    allowLoad: Boolean,
): ModelSyncAction = when {
    // Cloud mode keeps no model in memory.
    !useLocal -> if (loaded != null) ModelSyncAction.UNLOAD else ModelSyncAction.NONE
    // Nothing loaded: the next dictation loads it with the new settings, unless loading now is asked for.
    loaded == null -> if (allowLoad && wanted != null) ModelSyncAction.LOAD else ModelSyncAction.NONE
    wanted == null -> ModelSyncAction.UNLOAD
    needsReload(loaded, loadedUsesLanguage, wanted) -> ModelSyncAction.RELOAD
    else -> ModelSyncAction.NONE
}
