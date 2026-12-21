package io.github.oorgalorg.budgie

// PR 2 (docs/specs/02-cloud-requests.md, "Error messages"): rewritten from the description.
// Only the interface is left here; bodies are TODO("PR 2").

object ErrorMessages {
    fun cloud(error: String?, statusCode: Int?): String = TODO("PR 2")

    fun local(error: Throwable): String = TODO("PR 2")
}
