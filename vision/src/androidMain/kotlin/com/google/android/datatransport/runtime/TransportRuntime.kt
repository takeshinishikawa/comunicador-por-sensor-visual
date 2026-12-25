package com.google.android.datatransport.runtime

import android.content.Context
import com.google.android.datatransport.Encoding
import com.google.android.datatransport.Event
import com.google.android.datatransport.Transformer
import com.google.android.datatransport.Transport
import com.google.android.datatransport.TransportFactory

// Substitutos vazios: por que existem e o que conferir ao subir o MediaPipe, em ../DataTransport.kt.

internal interface Destination

internal object TransportRuntime : TransportFactory, Transport {
    @JvmStatic
    fun initialize(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    @JvmStatic
    fun getInstance(): TransportRuntime = this

    fun newFactory(@Suppress("UNUSED_PARAMETER") destination: Destination): TransportFactory = this

    override fun getTransport(name: String, payloadType: Class<*>, encoding: Encoding, transformer: Transformer): Transport = this

    override fun send(event: Event) = Unit
}
