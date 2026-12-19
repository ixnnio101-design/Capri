package com.capri.guitarrush

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MusicSearchPanel(onTrackSelected: (SearchTrack) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchTrack>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Поиск по названию песни или исполнителю") }
    val scope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("ПОИСК МУЗЫКИ", color=Color.White, fontSize=14.sp)
        OutlinedTextField(
            value=query, onValueChange={ query=it },
            modifier=Modifier.fillMaxWidth(),
            singleLine=true,
            placeholder={ Text("Например, название песни") }
        )
        Button(
            onClick={
                if (query.isNotBlank() && !loading) scope.launch {
                    loading=true
                    message="Ищу композиции…"
                    try {
                        results=withContext(Dispatchers.IO) { MusicSearch.search(query.trim()) }
                        message=if (results.isEmpty()) "Ничего не найдено. Попробуй другое название." else "Найдено: ${results.size}. Доступны короткие превью."
                    } catch (error: Exception) {
                        message=error.message ?: "Ошибка поиска. Проверь интернет."
                    } finally { loading=false }
                }
            },
            enabled=query.isNotBlank() && !loading,
            modifier=Modifier.fillMaxWidth()
        ) { Text(if (loading) "ПОИСК…" else "НАЙТИ") }
        Text(message, color=Color(0xFF9EABC0), fontSize=11.sp)
        LazyColumn(modifier=Modifier.heightIn(max=220.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
            items(results) { track ->
                Card(
                    modifier=Modifier.fillMaxWidth().clickable { onTrackSelected(track) },
                    colors=CardDefaults.cardColors(containerColor=Color(0xFF202B40))
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text(track.title, color=Color.White, fontSize=13.sp)
                        Text(track.artist + if (track.album.isNotBlank()) " · ${track.album}" else "", color=Color(0xFF9EABC0), fontSize=11.sp)
                        Text("Выбрать фрагмент · до 30 секунд", color=Color(0xFF54E5D2), fontSize=10.sp)
                    }
                }
            }
        }
    }
}
