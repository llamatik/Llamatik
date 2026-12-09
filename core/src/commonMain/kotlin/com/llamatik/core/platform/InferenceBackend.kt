package com.llamatik.core.platform

interface InferenceBackend {
    fun generateStream(prompt: String, stream: GenStream)

    /**
     * Starts [generateStream] and returns a handle that stops it. After [GenerationHandle.cancel] the
     * backend should stop producing output and call none of the [stream] callbacks.
     *
     * The default cannot stop the generation: its handle does nothing. Backends that return before
     * they finish should override it.
     */
    fun startStream(prompt: String, stream: GenStream): GenerationHandle {
        generateStream(prompt, stream)
        return GenerationHandle {}
    }
}

/** Stops a generation started by [InferenceBackend.startStream]. */
fun interface GenerationHandle {
    fun cancel()
}
