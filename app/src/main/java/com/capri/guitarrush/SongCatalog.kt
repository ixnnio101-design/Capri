package com.capri.guitarrush

private val openStringMidi = mapOf(1 to 64, 2 to 59, 3 to 55, 4 to 50, 5 to 45, 6 to 40)

data class NoteEvent(val stringNumber: Int, val fret: Int, val beat: Float) {
    val midi: Int get() = (openStringMidi[stringNumber] ?: 40) + fret
    val name: String get() = PitchDetector.noteName(midi)
}
data class PracticeSong(val id: String, val title: String, val subtitle: String, val bpm: Int, val notes: List<NoteEvent>)

object SongCatalog {
    private fun seq(values: List<Pair<Int, Int>>) =
        values.mapIndexed { i, p -> NoteEvent(p.first, p.second, i.toFloat()) }

    val songs = listOf(
        PracticeSong("warmup", "Разминка", "Открытые струны · начинающий", 72,
            seq(listOf(6 to 0,5 to 0,4 to 0,3 to 0,2 to 0,1 to 0,2 to 0,3 to 0,4 to 0,5 to 0,6 to 0,5 to 0,4 to 0,3 to 0,2 to 0,1 to 0))),
        PracticeSong("melody", "Мелодия", "Простая мелодия · начинающий", 88,
            seq(listOf(1 to 0,1 to 3,1 to 5,1 to 3,1 to 0,2 to 3,2 to 1,2 to 3,1 to 0,1 to 0,1 to 0,1 to 3,1 to 3,1 to 3,1 to 0,1 to 0,1 to 0))),
        PracticeSong("arpeggio", "Арпеджио", "Перебор · средний", 76,
            seq(listOf(6 to 0,3 to 0,2 to 0,1 to 0,2 to 0,3 to 0,6 to 2,3 to 2,2 to 1,1 to 1,2 to 1,3 to 2,6 to 3,3 to 2,2 to 1,1 to 0,2 to 1,3 to 2)))
    )
}
