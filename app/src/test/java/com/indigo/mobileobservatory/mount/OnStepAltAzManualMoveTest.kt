package com.indigo.mobileobservatory.mount

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class OnStepAltAzManualMoveTest {
    private class Endpoint(val reply: (String) -> String) : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        val commands = CopyOnWriteArrayList<String>()
        @Volatile private var client: Socket? = null
        private val worker = Thread {
            runCatching {
                val socket = server.accept().also { client = it }
                val buffer = StringBuilder()
                while (!socket.isClosed) {
                    val value = socket.getInputStream().read()
                    if (value < 0) break
                    buffer.append(value.toChar())
                    if (value.toChar() != '#') continue
                    val command = buffer.toString()
                    buffer.clear()
                    commands += command
                    val response = reply(command)
                    if (response.isNotEmpty()) {
                        socket.getOutputStream().apply { write(response.toByteArray()); flush() }
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        fun awaitCommandCount(expected: Int) {
            val deadline = System.nanoTime() + 2_000_000_000L
            while (commands.size < expected && System.nanoTime() < deadline) Thread.sleep(10)
        }

        override fun close() {
            runCatching { client?.close() }
            server.close()
            worker.join(1000)
        }
    }

    @Test
    fun onStepAltAzManualEastMovesClockwiseAndWestMovesCounterClockwise() = runBlocking {
        Endpoint { command ->
            when (command) {
                ":GR#" -> "10:00:00#"
                ":GD#" -> "+20*00:00#"
                ":GVP#" -> "OnStepX#"
                ":GU#" -> "NpAN160#"
                else -> ""
            }
        }.use { endpoint ->
            val controller = Lx200MountController { 100 }
            try {
                controller.connectTcp("127.0.0.1", endpoint.port, protocol = MountProtocolType.LX200_ONSTEP)
                endpoint.commands.clear()

                controller.startMove(MountDirection.EAST)
                controller.stopMove(MountDirection.EAST)
                controller.startMove(MountDirection.WEST)
                controller.stopMove(MountDirection.WEST)
                controller.startMove(MountDirection.NORTH)
                controller.stopMove(MountDirection.NORTH)
                endpoint.awaitCommandCount(9)

                assertEquals(
                    listOf(":Mw#", ":Qw#", ":Q#", ":Me#", ":Qe#", ":Q#", ":Mn#", ":Qn#", ":Q#"),
                    endpoint.commands.toList()
                )
            } finally {
                controller.disconnect()
            }
        }
    }

    @Test
    fun onStepEquatorialManualMoveKeepsStandardEastWestCommands() = runBlocking {
        Endpoint { command ->
            when (command) {
                ":GR#" -> "10:00:00#"
                ":GD#" -> "+20*00:00#"
                ":GVP#" -> "OnStepX#"
                ":GU#" -> "NpEW160#"
                else -> ""
            }
        }.use { endpoint ->
            val controller = Lx200MountController { 100 }
            try {
                controller.connectTcp("127.0.0.1", endpoint.port, protocol = MountProtocolType.LX200_ONSTEP)
                endpoint.commands.clear()

                controller.startMove(MountDirection.EAST)
                controller.stopMove(MountDirection.EAST)
                controller.startMove(MountDirection.WEST)
                controller.stopMove(MountDirection.WEST)
                endpoint.awaitCommandCount(6)

                assertEquals(
                    listOf(":Me#", ":Qe#", ":Q#", ":Mw#", ":Qw#", ":Q#"),
                    endpoint.commands.toList()
                )
            } finally {
                controller.disconnect()
            }
        }
    }

    @Test
    fun onStepAltAzGuideStopDoesNotInvertWireDirection() = runBlocking {
        Endpoint { command ->
            when (command) {
                ":GR#" -> "10:00:00#"
                ":GD#" -> "+20*00:00#"
                ":GVP#" -> "OnStepX#"
                ":GU#" -> "NpAN160#"
                ":GT#" -> "60.16427#"
                ":MGe500#" -> "1"
                else -> ""
            }
        }.use { endpoint ->
            val controller = Lx200MountController { 100 }
            try {
                controller.connectTcp("127.0.0.1", endpoint.port, protocol = MountProtocolType.LX200_ONSTEP)
                controller.readTracking()
                endpoint.commands.clear()

                controller.startGuidePulse(MountDirection.EAST, 500)
                controller.stopGuidePulse(MountDirection.EAST)
                endpoint.awaitCommandCount(3)

                assertEquals(
                    listOf(":MGe500#", ":Qe#", ":Q#"),
                    endpoint.commands.toList()
                )
            } finally {
                controller.disconnect()
            }
        }
    }
}
