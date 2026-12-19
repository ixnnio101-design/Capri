package com.capri.guitarrush

data class NoteEvent(val midi: Int, val beat: Float) {
    val name: String get() = PitchDetector.noteName(midi)
}
data class PracticeSong(val id: String, val title: String, val subtitle: String, val bpm: Int, val notes: List<NoteEvent>)
object SongCatalog {
    val songs = listOf(
        PracticeSong("warmup", "Разминка", "Открытые струны · начинающий", 72,
            listOf(40,45,50,55,59,64,59,55,50,45,40,45,50,55,59,64).mapIndexed { i,n -> NoteEvent(n,i.toFloat()) }),
        PracticeSong("melody", "Мелодия", "Одни ноты · начинающий", 88,
            listOf(64,67,69,67,64,62,60,62,64,64,64,67,67,67,64,64,64).mapIndexed { i,n -> NoteEvent(n,i.toFloat()) }),
        PracticeSong("arpeggio", "Арпеджио", "Перебор · средний", 76,
            listOf(40,47,52,55,52,47,38,45,50,54,50,45,36,43,48,52,48,43).mapIndexed { i,n -> NoteEvent(n,i.toFloat()) })
    )
}
