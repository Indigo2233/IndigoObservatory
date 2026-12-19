package com.indigo.mobileobservatory.camera

data class Roi(val x: Int, val y: Int, val width: Int, val height: Int)

data class TempHistoryPoint(val timestampMs: Long, val sensorTenths: Int, val powerPct: Float)

val CameraBinningOptions = listOf(1, 2, 3, 4)
