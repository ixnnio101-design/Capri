package com.capri.guitarrush

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt

private val Night = Color(0xFF0B1020)
private val Panel = Color(0xFF151E32)
private val Cyan = Color(0xFF54E5D2)
private val Purple = Color(0xFF9A8CFF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = darkColorScheme(primary=Cyan, background=Night, surface=Panel)) { GuitarApp() } }
    }
}

@Composable
private fun GuitarApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val detector = remember { PitchDetector() }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var audioName by remember { mutableStateOf<String?>(null) }
    var isPreview by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var clipStart by remember { mutableFloatStateOf(0f) }
    var clipLength by remember { mutableFloatStateOf(30f) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var selected by remember { mutableStateOf(SongCatalog.songs.first()) }
    var importedSong by remember { mutableStateOf<PracticeSong?>(null) }
    var latencyOffsetMs by remember { mutableIntStateOf(context.getSharedPreferences("capri_settings", 0).getInt("mic_latency_ms", 0)) }
    var analyzingAudio by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var elapsed by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableStateOf<PitchEstimate?>(null) }
    var score by remember { mutableIntStateOf(0) }
    var combo by remember { mutableIntStateOf(0) }
    var hits by remember { mutableIntStateOf(0) }
    var nextNote by remember { mutableIntStateOf(0) }
    var sessionStartNs by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf("Выбери тренировку и нажми «Старт»") }
    val midiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "MIDI-трек"
                importedSong = MidiChartImporter.import(context, uri, displayName)
                selected = importedSong!!
                status = "Импортировано нот: " + selected.notes.size
            }.onFailure { status = it.message ?: "Не удалось открыть MIDI" }
        }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            audioUri = uri
            isPreview = false
            clipStart = 0f
            clipLength = 30f
            audioName = uri.lastPathSegment ?: "Аудиофайл"
            status = "Аудио выбрано. Оно будет воспроизводиться во время упражнения."
        }
    }
    fun begin() {
        playing=true; elapsed=0f; score=0; combo=0; hits=0; nextNote=0; pitch=null
        detector.start(scope)
        mediaPlayer?.release()
        mediaPlayer = audioUri?.let { runCatching { MediaPlayer.create(context, it)?.apply {
            if (isPreview && clipStart > 0f) seekTo((clipStart * 1000f).toInt())
            if (android.os.Build.VERSION.SDK_INT >= 23) playbackParams = PlaybackParams().setSpeed(speed)
            start()
        } }.getOrNull() }
        if (audioUri != null && mediaPlayer == null) status = "Не удалось открыть аудио; упражнение продолжится без музыки."
        sessionStartNs = System.nanoTime()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else status="Нужен доступ к микрофону"
    }
    val latestPlayer by rememberUpdatedState(mediaPlayer)
    LaunchedEffect(latencyOffsetMs) { context.getSharedPreferences("capri_settings", 0).edit().putInt("mic_latency_ms", latencyOffsetMs).apply() }
    DisposableEffect(Unit) { onDispose { detector.stop(); latestPlayer?.release() } }
    LaunchedEffect(playing) {
        if (playing) {
            val start=System.nanoTime()
            while (isActive && playing) {
                elapsed=mediaPlayer?.let { if (it.isPlaying || it.currentPosition > 0) (it.currentPosition / 1000f - if (isPreview) clipStart else 0f).coerceAtLeast(0f) else (System.nanoTime()-start)/1_000_000_000f } ?: (System.nanoTime()-start)/1_000_000_000f
                pitch=detector.latestEstimate()
                val expected = selected.notes.getOrNull(nextNote)
                if (expected != null) {
                    val targetSeconds = (expected.beat + 1f) * 60f / selected.bpm
                    if (elapsed >= targetSeconds + 0.20f) {
                        val targetNs = sessionStartNs + (targetSeconds * 1_000_000_000.0).toLong() + latencyOffsetMs * 1_000_000L
                        val chord = selected.notes.drop(nextNote).takeWhile { abs(it.beat - expected.beat) < 0.001f }
                        val heard = detector.bestEstimates(targetNs - 200_000_000L, targetNs + 200_000_000L)
                        val matched = chord.all { target -> heard.any { abs(it.midi - target.midi) <= 1 && it.confidence >= 0.22 } }
                        if (matched) {
                            score += 100 * chord.size; combo++; hits += chord.size
                            status = if (chord.size > 1) "Аккорд распознан · ${chord.size} ноты" else "Точно · ${expected.name}"
                        } else {
                            combo = 0
                            val targetNames = chord.joinToString(" + ") { it.name }
                            val heardNames = heard.joinToString(" + ") { PitchDetector.noteName(it.midi) }
                            status = if (heard.isEmpty()) "Пропуск · нужна ${targetNames}" else "Нужна ${targetNames} · услышано ${heardNames}"
                        }
                        nextNote += chord.size
                    }
                }
                val lastNote = selected.notes.lastOrNull()
                val chartFinished = lastNote == null || (nextNote >= selected.notes.size && elapsed > (lastNote.beat + 1f) * 60f / selected.bpm + 0.25f)
                val audioFinished = mediaPlayer?.let { player ->
                    if (isPreview && player.currentPosition >= ((clipStart + clipLength) * 1000f).toInt()) true
                    else !player.isPlaying && player.currentPosition >= player.duration - 100
                } == true
                if ((mediaPlayer == null && chartFinished) || audioFinished) {
                    playing=false; detector.stop(); mediaPlayer?.release(); mediaPlayer=null
                    status="Готово · $hits из ${selected.notes.size} попаданий"
                }
                delay(24)
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color=Night) {
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("CAPRI", color=Cyan, fontSize=13.sp, fontWeight=FontWeight.Bold, letterSpacing=3.sp)
                    Text("Guitar Rush", color=Color.White, fontSize=28.sp, fontWeight=FontWeight.ExtraBold)
                }
                Text("BETA 0.1", color=Purple, fontSize=11.sp)
            }
            if (!playing) {
                Text("Выбери тренировку", color=Color.White, fontSize=18.sp, fontWeight=FontWeight.Bold)
                MusicSearchPanel { track ->
                    scope.launch {
                        status = "Загружаю превью…"
                        try {
                            val file = withContext(Dispatchers.IO) { MusicSearch.downloadPreview(context, track) }
                            audioUri = Uri.fromFile(file)
                            audioName = "${track.title} — ${track.artist}"
                            isPreview = true
                            clipStart = 0f
                            clipLength = 30f
                            status = "Выбрано превью: ${track.title}"
                        } catch (error: Exception) {
                            status = error.message ?: "Не удалось загрузить превью"
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick={midiPicker.launch(arrayOf("audio/midi", "audio/x-midi", "application/octet-stream", "*/*"))}, modifier=Modifier.weight(1f)) { Text("ИМПОРТ MIDI") }
                    OutlinedButton(onClick={audioPicker.launch(arrayOf("audio/*"))}, modifier=Modifier.weight(1f)) { Text("ВЫБРАТЬ АУДИО") }
                }
                if (audioName != null) {
                    Text("Аудио: " + audioName, color=Cyan, fontSize=11.sp)
                    Text("Скорость: ${(speed * 100).roundToInt()}%", color=Color(0xFFB7C2D4), fontSize=12.sp)
                    Slider(value=speed, onValueChange={ speed=it }, valueRange=0.5f..1.25f, steps=14)
                    if (isPreview) {
                        Text("Фрагмент: ${clipStart.roundToInt()}–${(clipStart + clipLength).roundToInt()} сек. (превью до 30 сек.)", color=Color(0xFFB7C2D4), fontSize=12.sp)
                        Slider(value=clipStart, onValueChange={ clipStart=it.coerceAtMost(30f-clipLength) }, valueRange=0f..25f, steps=24)
                        Slider(value=clipLength, onValueChange={ clipLength=it.coerceIn(5f,30f-clipStart) }, valueRange=5f..30f, steps=24)
                    }
                    OutlinedButton(onClick={
                        val sourceUri = audioUri
                        if (sourceUri != null && !analyzingAudio) scope.launch {
                            analyzingAudio = true
                            try {
                                val chart = withContext(Dispatchers.IO) { AudioChartImporter.createChart(context, sourceUri, audioName ?: "Аудиотрек") }
                                val playableChart = if (isPreview) {
                                    val from = clipStart
                                    val until = clipStart + clipLength
                                    chart.copy(notes = chart.notes.filter { it.beat + 1f >= from && it.beat + 1f <= until }
                                        .map { it.copy(beat = it.beat - from) })
                                } else chart
                                require(playableChart.notes.isNotEmpty()) { "В выбранном фрагменте не удалось найти ноты. Попробуй другой момент." }
                                importedSong = playableChart
                                selected = playableChart
                                status = "Автодорожка создана: ${playableChart.notes.size} нот. Проверь точность на слух."
                            } catch (error: Exception) {
                                status = error.message ?: "Не удалось создать дорожку из аудио"
                            } finally {
                                analyzingAudio = false
                            }
                        }
                    }, enabled=!analyzingAudio, modifier=Modifier.fillMaxWidth()) {
                        Text(if (analyzingAudio) "АНАЛИЗИРУЮ АУДИО…" else "СОЗДАТЬ ЧЕРНОВУЮ ДОРОЖКУ ИЗ АУДИО")
                    }
                }
                Text("Калибровка микрофона: ${latencyOffsetMs} мс", color=Color(0xFFB7C2D4), fontSize=12.sp)
                Slider(value=latencyOffsetMs.toFloat(), onValueChange={latencyOffsetMs=it.roundToInt()}, valueRange=-150f..300f, steps=44)
                Text("Начни с 0 мс. Если ноты распознаются с опозданием, увеличь значение.", color=Color(0xFF7F90AA), fontSize=10.sp)
                val availableSongs = SongCatalog.songs + listOfNotNull(importedSong)
                LazyColumn(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    items(availableSongs) { song ->
                        Card(onClick={selected=song; status="Выбрано: ${song.title}"}, colors=CardDefaults.cardColors(containerColor=if(selected.id==song.id) Color(0xFF20384A) else Panel), shape=RoundedCornerShape(18.dp)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment=Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(song.title, color=Color.White, fontWeight=FontWeight.Bold, fontSize=17.sp)
                                    Text(song.subtitle, color=Color(0xFF9EABC0), fontSize=12.sp)
                                }
                                Text("${song.bpm} BPM", color=Cyan, fontWeight=FontWeight.Bold)
                            }
                        }
                    }
                }
                Card(colors=CardDefaults.cardColors(containerColor=Panel), shape=RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text("Как играть", color=Color.White, fontWeight=FontWeight.Bold)
                        Text("Смотри на ноту, которая движется к линии. Сыграй её на гитаре в нужный момент. Микрофон сравнит высоту звука с нужной нотой.", color=Color(0xFFB7C2D4), fontSize=13.sp)
                    }
                }
                Button(onClick={
                    if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) begin()
                    else permission.launch(Manifest.permission.RECORD_AUDIO)
                }, modifier=Modifier.fillMaxWidth().height(54.dp), shape=RoundedCornerShape(16.dp)) { Text("СТАРТ", fontWeight=FontWeight.Bold) }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                    Stat("СЧЁТ",score.toString()); Stat("КОМБО","×$combo"); Stat("ПОПАДАНИЯ",hits.toString())
                }
                GameTrack(selected,elapsed)
                Card(colors=CardDefaults.cardColors(containerColor=Panel), shape=RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment=Alignment.CenterHorizontally) {
                        Text("МИКРОФОН СЛЫШИТ", color=Color(0xFF8F9DB4), fontSize=10.sp, letterSpacing=2.sp)
                        Text(pitch?.let{PitchDetector.noteName(it.midi)} ?: "—", color=Cyan, fontSize=34.sp, fontWeight=FontWeight.ExtraBold)
                        Text(pitch?.let{"${it.frequency.roundToInt()} Гц"} ?: "Сыграй отдельную ноту", color=Color(0xFFB7C2D4), fontSize=12.sp)
                    }
                }
                Text(status, color=Color.White, fontSize=14.sp)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick={playing=false; detector.stop(); mediaPlayer?.stop(); mediaPlayer?.release(); mediaPlayer=null; status="Тренировка остановлена"}, modifier=Modifier.fillMaxWidth().height(52.dp)) { Text("ЗАВЕРШИТЬ") }
            }
        }
    }
}

@Composable
private fun Stat(label:String,value:String) {
    Column(horizontalAlignment=Alignment.CenterHorizontally) {
        Text(label,color=Color(0xFF8391A8),fontSize=9.sp,letterSpacing=1.sp)
        Text(value,color=Color.White,fontSize=20.sp,fontWeight=FontWeight.Bold)
    }
}

@Composable
private fun GameTrack(song:PracticeSong,elapsed:Float) {
    val beatDuration=60f/song.bpm
    val pulse by rememberInfiniteTransition(label="pulse").animateFloat(0.82f,1f,infiniteRepeatable(tween(500,easing=LinearEasing),RepeatMode.Reverse),label="pulse")
    Card(Modifier.fillMaxWidth().height(360.dp),colors=CardDefaults.cardColors(containerColor=Color(0xFF10192B)),shape=RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Text(song.title,color=Color.White,fontWeight=FontWeight.Bold)
            Text("ИГРОВАЯ ДОРОЖКА · 6 СТРУН",color=Color(0xFF7F90AA),fontSize=9.sp,letterSpacing=1.sp)
            Canvas(Modifier.fillMaxSize().padding(top=12.dp)) {
                val laneW=size.width/6f
                val hitY=size.height*0.82f
                for(i in 0..5) drawLine(Color(0xFF34445D),Offset(laneW*(i+0.5f),0f),Offset(laneW*(i+0.5f),size.height),2f)
                drawLine(Cyan.copy(alpha=pulse),Offset(0f,hitY),Offset(size.width,hitY),4f,cap=StrokeCap.Round)
                val nowBeat=elapsed/beatDuration
                song.notes.forEach { note ->
                    val y=hitY-((note.beat-nowBeat+1f)*size.height*0.30f)
                    if(y in -20f..size.height+20f) {
                        val lane=6-note.stringNumber
                        val x=laneW*(lane+0.5f)
                        drawCircle(if(abs(note.beat-nowBeat)<0.18f) Cyan else Purple,13f,Offset(x,y))
                        drawCircle(Color.White.copy(alpha=0.8f),4f,Offset(x,y))
                    }
                }
            }
        }
    }
}
