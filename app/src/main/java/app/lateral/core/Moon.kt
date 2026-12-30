package app.lateral.core

import java.time.Duration
import java.time.Instant

/** Una luna nueva y lo que tarda de media en repetirse. */
private val NewMoon = Instant.parse("2000-01-06T18:14:00Z")
private const val MONTH_DAYS = 29.530588853

/** Fase de la luna, de 0 a 1: 0 nueva, 0,25 creciente, 0,5 llena, 0,75 menguante. Se desvía medio día como mucho. */
fun moonPhase(at: Instant): Float {
    val turns = Duration.between(NewMoon, at).seconds / 86_400.0 / MONTH_DAYS
    return (turns - Math.floor(turns)).toFloat()
}
