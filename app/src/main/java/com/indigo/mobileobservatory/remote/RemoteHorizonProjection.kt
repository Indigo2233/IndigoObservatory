package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.horizon.HorizonDomainBridge
import com.indigo.mobileobservatory.horizon.HorizonProfile
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** A poll carries only an opaque revision. Never export profile names, files or site coordinates. */
internal class RemoteHorizonProjection(private val active: () -> HorizonProfile?) {
    class Overlay(val profile: HorizonProfile) {
        val revision = UUID.randomUUID().toString()
        val json: String by lazy {
            val points = HorizonDomainBridge.sampleUniform(profile.points, 2.0)
            JSONObject()
                .put("revision", revision)
                .put("points", JSONArray(HorizonDomainBridge.toStarMapJson(points)))
                .toString()
        }
    }

    private var cached: Overlay? = null

    @Synchronized
    fun current(): Overlay? {
        // The repository exposes immutable snapshots. Equal millisecond timestamps
        // are possible when two edits or profile changes arrive together.
        val profile = active()?.takeIf { it.points.isNotEmpty() }
        if (cached?.profile !== profile) cached = profile?.let(::Overlay)
        return cached
    }
}
