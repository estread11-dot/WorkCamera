package com.workcamera.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.settings.Connection
import com.workcamera.app.ui.SetupViewModel.Step

@Composable
fun SettingsScreen(vm: SetupViewModel, back: () -> Unit) = Page("Подключение к Telegram", back) { modifier ->
    val settings by vm.settings.collectAsStateWithLifecycle()
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (settings.loaded) {
            val connection = settings.connection
            BotStep(vm, connection)
            if (connection != null) GroupStep(vm, connection)
            if (connection?.chatId != null) CheckStep(vm)
        }
        GalleryWarning()
    }
}

@Composable
private fun BotStep(vm: SetupViewModel, connection: Connection?) = StepCard("1. Бот") {
    val context = LocalContext.current
    var changing by rememberSaveable(connection?.botName) { mutableStateOf(connection == null) }
    if (!changing && connection != null) {
        Done("Бот @${connection.botName} подключён.", "Сменить бота") { changing = true }
        return@StepCard
    }

    Text("Бот — помощник, который выкладывает снимки в группу. Доступа к вашему аккаунту Telegram у него нет.")
    Text(
        "Откройте BotFather и отправьте ему команду «/\u2060newbot».\n" +
            "Он спросит имя бота (любое), а потом логин: латинскими буквами, в конце обязательно bot.\n" +
            "В последнем ответе будет токен — длинная строка из цифр и букв. Нажмите на неё, она скопируется.",
    )
    WideOutlined("Открыть BotFather") { context.openTelegram("BotFather") }
    Wide("Вставить токен", vm.busy == Step.BOT) { vm.saveToken(context.clipboardText()) }
    if (connection != null) TextButton({ changing = false }) { Text("Оставить @${connection.botName}") }
    Result(vm, Step.BOT)
}

@Composable
private fun GroupStep(vm: SetupViewModel, connection: Connection) = StepCard("2. Группа") {
    val context = LocalContext.current
    var changing by rememberSaveable(connection.chatId) { mutableStateOf(connection.chatId == null) }
    if (!changing) {
        Done("Снимки идут в «${connection.chatTitle}».", "Выбрать другую группу") { changing = true }
        return@StepCard
    }

    Text("Нажмите кнопку, выберите в Telegram свою закрытую группу и подтвердите добавление бота. Потом вернитесь сюда.")
    Text(
        "Группы ещё нет? Сначала создайте её: в Telegram нажмите кнопку с карандашом, затем «Создать группу». " +
            "Участников можно не добавлять. Новая группа сразу закрытая.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // Вернулись из Telegram: ищем группу сами, чтобы не нажимать лишнюю кнопку.
    var returning by rememberSaveable { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (returning) search = true
        onPauseOrDispose { }
    }
    LaunchedEffect(search) {
        if (search) {
            returning = false
            search = false
            vm.findGroups()
        }
    }
    WideOutlined("Добавить бота в группу") {
        returning = true
        context.openTelegram(connection.botName, "startgroup=connect")
    }
    Wide("Найти группу", vm.busy == Step.GROUP) { vm.findGroups() }
    if (vm.groups.isNotEmpty()) Text("Найдено. Нажмите на свою группу:")
    vm.groups.forEach { chat -> WideOutlined(chat.title) { vm.chooseGroup(chat) } }
    if (connection.chatId != null) TextButton({ changing = false }) { Text("Оставить «${connection.chatTitle}»") }
    Result(vm, Step.GROUP)
}

@Composable
private fun CheckStep(vm: SetupViewModel) = StepCard("3. Проверка") {
    Text("В группе появится короткое сообщение от бота.")
    Wide("Проверить связь", vm.busy == Step.CHECK) { vm.check() }
    Result(vm, Step.CHECK)
}

@Composable
private fun GalleryWarning() = StepCard("Чтобы снимки не попали в галерею") {
    Text(
        "Это приложение в галерею ничего не кладёт. Но туда умеет сохранять сам Telegram, когда показывает вам группу.\n\n" +
            "Откройте в Telegram: Настройки → Данные и память → Сохранять в галерее. Напротив групп должно быть выключено.",
    )
}

@Composable
private fun StepCard(title: String, content: @Composable () -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainer),
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

@Composable
private fun Done(text: String, change: String, onChange: () -> Unit) {
    Text(text, color = Good)
    TextButton(onChange) { Text(change) }
}

@Composable
private fun Result(vm: SetupViewModel, step: Step) {
    val note = vm.note?.takeIf { it.step == step } ?: return
    Text(note.text, color = if (note.good) Good else Bad)
}

@Composable
private fun Wide(text: String, busy: Boolean, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(text)
        }
    }

@Composable
private fun WideOutlined(text: String, onClick: () -> Unit) =
    SecondaryButton(onClick, Modifier.fillMaxWidth()) { Text(text) }

private fun Context.clipboardText(): String =
    getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()

/** Открывает чат в приложении Telegram, а если его нет — на сайте. */
private fun Context.openTelegram(name: String, parameter: String? = null) {
    val inApp = "tg://resolve?domain=$name" + parameter?.let { "&$it" }.orEmpty()
    val onSite = "https://t.me/$name" + parameter?.let { "?$it" }.orEmpty()
    for (link in listOf(inApp, onSite)) {
        try {
            return startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (_: ActivityNotFoundException) {
        }
    }
}
