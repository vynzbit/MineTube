package com.minetube.signaling

import kotlin.random.Random

/** Short, human-friendly room code shared between the two phones (via Firebase). */
object RoomCode {
    fun generate(): String = buildString { repeat(6) { append(Random.nextInt(0, 10)) } }
}
