package com.mcarplay.app.ui.kit
fun main() {
    val cases = listOf(
        Triple(false, 800, 1f) to false,
        Triple(true, 359, 1f) to false,
        Triple(true, 500, 1.31f) to false,
        Triple(true, 360, 1.3f) to true,
        Triple(true, 600, 1f) to true,
        Triple(true, 0, 1f) to false,
        Triple(true, 600, 2f) to false,
    )
    cases.forEach { (input, expected) -> check(UiLayoutPolicy.useFixedHero(input.first, input.second, input.third) == expected) }
    println("UiLayoutPolicy Kotlin JVM: ${cases.size} cases passed")
}
