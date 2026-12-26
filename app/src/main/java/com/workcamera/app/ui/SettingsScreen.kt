package com.workcamera.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.workcamera.app.R
import com.workcamera.app.settings.Secrets
import com.workcamera.app.telegram.CodeSentTo
import com.workcamera.app.telegram.Group
import com.workcamera.app.telegram.SignIn
import com.workcamera.app.ui.SetupViewModel.Step

@Composable
fun SettingsScreen(vm: SetupViewModel, back: () -> Unit) {
    val secrets by vm.secrets.collectAsStateWithLifecycle()
    val signIn by vm.signIn.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val saved = secrets

    val done = when {
        saved == null || !saved.hasKeys || signIn is SignIn.NeedKeys -> 0
        signIn !is SignIn.Ready -> 1
        saved.chatId == null -> 2
        else -> 3
    }
    val subtitle = when (done) {
        0 -> "Шаг 1 из 3. Ключи Telegram"
        1 -> "Шаг 2 из 3. Вход в аккаунт"
        2 -> "Шаг 3 из 3. Группа для снимков"
        else -> "Всё готово, можно снимать"
    }
    // Пока на экране ключи, код или пароль, его нельзя ни сфотографировать, ни подсмотреть в списке приложений.
    if (done < 2) HideFromScreenshots()
    Page("Подключение", subtitle, back) {
        Progress(done)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (saved == null) return@Column
            // Когда всё подключено, важнее всего группа: она идёт первой.
            if (done == 3) GroupCard(vm, saved)
            KeysCard(vm, saved, signIn, current = done == 0)
            if (done >= 1) SignInCard(vm, signIn, online)
            if (done == 2) GroupCard(vm, saved)
            GalleryCard()
        }
    }
}

@Composable
private fun Progress(done: Int) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    repeat(3) { index ->
        val color by animateColorAsState(
            if (index < done) Palette.SkyDeep else if (index == done) Palette.Sky.copy(alpha = 0.55f) else Color.White,
            label = "шаг",
        )
        Box(Modifier.weight(1f).height(7.dp).background(color, CircleShape))
    }
}

@Composable
private fun KeysCard(vm: SetupViewModel, saved: Secrets, signIn: SignIn, current: Boolean) {
    val context = LocalContext.current
    var changing by rememberSaveable { mutableStateOf(false) }
    if (!current && !changing) {
        // Пока вход выполнен, менять ключи незачем: сначала надо выйти из аккаунта.
        val change: (() -> Unit)? = if (signIn is SignIn.Ready) null else ({ changing = true })
        DoneCard("Ключи Telegram", "api_id: ${saved.apiId}", "Изменить", change)
        return
    }

    StepCard(R.drawable.ic_key, "Ключи Telegram") {
        Explain("Это api_id и api_hash, которые Telegram выдал вам на сайте my.telegram.org в разделе «API development tools».")
        Explain(
            "Это как пин-код от карты: вводите их только здесь и никому не показывайте. " +
                "Набрать нужно один раз, приложение запомнит их в зашифрованном виде.",
        )
        // Ключи не попадают в сохраняемое состояние экрана, поэтому здесь remember, а не rememberSaveable.
        var id by remember { mutableStateOf("") }
        var hash by remember { mutableStateOf("") }
        val submit = {
            changing = false
            vm.useKeys(id, hash)
        }
        Field("api_id", id, { typed -> id = typed.filter { it.isDigit() } }, KeyboardType.Number)
        HashField(hash, { hash = it }, submit)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SoftButton("Открыть сайт", { context.openLink("https://my.telegram.org/apps") }, Modifier.weight(1f))
            SoftButton(
                "Вставить",
                {
                    val (foundId, foundHash) = findKeys(context.clipboardText())
                    foundId?.let { id = it }
                    foundHash?.let { hash = it }
                },
                Modifier.weight(1f),
            )
        }
        SkyButton(
            "Дальше", submit, Modifier.fillMaxWidth(),
            enabled = id.isNotBlank() && hash.length == API_HASH_LENGTH,
            busy = vm.busy == Step.KEYS,
        )
        val refusal = (signIn as? SignIn.NeedKeys)?.refusal
        if (refusal != null) Text(signInText(refusal), color = tones.bad, style = MaterialTheme.typography.bodyMedium)
        Result(vm, Step.KEYS)
    }
}

@Composable
private fun SignInCard(vm: SetupViewModel, state: SignIn, online: Boolean) {
    if (state is SignIn.Ready) {
        var leaving by remember { mutableStateOf(false) }
        DoneCard("Вы вошли в Telegram", state.name, "Выйти") { leaving = true }
        if (leaving) LeaveDialog(onLeave = { leaving = false; vm.signOut() }, onStay = { leaving = false })
        return
    }
    val busy = vm.busy == Step.SIGN_IN
    StepCard(R.drawable.ic_person, "Вход в аккаунт") {
        if (!online) {
            Text(
                "Подключаюсь к Telegram. Если это долго, проверьте интернет. " +
                    "Если Telegram у вас работает только через VPN, включите VPN.",
                color = tones.warn,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        when (state) {
            SignIn.NeedPhone -> PhoneForm(vm, busy)
            is SignIn.NeedCode -> CodeForm(vm, state, busy)
            SignIn.NeedEmail -> OneField(
                "Telegram просит указать почту, на которую будут приходить коды для входа.",
                "Почта", KeyboardType.Email, "Дальше", busy, vm::sendEmail,
            )
            is SignIn.NeedEmailCode -> OneField(
                "Код для входа отправлен на почту ${state.email}.",
                "Код из письма", KeyboardType.Number, "Войти", busy, vm::sendEmailCode,
            )
            is SignIn.NeedPassword -> OneField(
                "У аккаунта включён облачный пароль. Введите его." +
                    if (state.hint.isBlank()) "" else "\nПодсказка: ${state.hint}",
                "Облачный пароль", KeyboardType.Password, "Войти", busy, vm::sendPassword,
            )
            is SignIn.NeedOfficialApp -> {
                Text(
                    if (state.notRegistered) {
                        "На этот номер нет аккаунта Telegram. Проверьте номер."
                    } else {
                        "Telegram не отправляет код на этот номер стороннему приложению. " +
                            "Войдите сначала в официальное приложение Telegram, код придёт туда."
                    },
                    color = tones.bad,
                    style = MaterialTheme.typography.bodyMedium,
                )
                PhoneForm(vm, busy)
            }
            else -> Waiting()
        }
        Result(vm, Step.SIGN_IN)
    }
}

@Composable
private fun LeaveDialog(onLeave: () -> Unit, onStay: () -> Unit) = Sheet("Выйти из аккаунта?", onStay) {
    Explain("Неотправленные снимки останутся на телефоне и подождут следующего входа.")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SoftButton("Выйти", onLeave, Modifier.weight(1f), color = tones.bad)
        SkyButton("Остаться", onStay, Modifier.weight(1f))
    }
}

@Composable
private fun PhoneForm(vm: SetupViewModel, busy: Boolean) = OneField(
    "Номер, на который зарегистрирован ваш Telegram, с кодом страны.",
    "Номер телефона", KeyboardType.Phone, "Получить код", busy, vm::sendPhone,
)

@Composable
private fun CodeForm(vm: SetupViewModel, state: SignIn.NeedCode, busy: Boolean) {
    var otherPhone by remember { mutableStateOf(false) }
    if (otherPhone) return PhoneForm(vm, busy)
    val where = when (state.sentTo) {
        CodeSentTo.TELEGRAM_APP -> "Код пришёл в приложение Telegram, в чат «Telegram»."
        CodeSentTo.SMS -> "Код отправлен в СМС на ${state.phone}."
        CodeSentTo.CALL -> "Telegram позвонит на ${state.phone} и сообщит код."
        CodeSentTo.OTHER -> "Telegram отправил код для входа."
    }
    OneField("$where Введите его только здесь и никому не сообщайте.", "Код", KeyboardType.Number, "Войти", busy, vm::sendCode)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        TextAction("Прислать ещё раз", onClick = vm::resendCode)
        TextAction("Другой номер") { otherPhone = true }
    }
}

@Composable
private fun GroupCard(vm: SetupViewModel, saved: Secrets) {
    val busy = vm.busy == Step.GROUP
    var changing by rememberSaveable(saved.chatId) { mutableStateOf(saved.chatId == null) }
    LaunchedEffect(changing, saved.chatId) {
        if (changing) vm.loadGroups() else vm.refreshChosen()
    }
    if (changing) ChooseGroup(vm, saved, busy, keep = { changing = false }) else ChosenGroup(vm, saved) { changing = true }
}

@Composable
private fun ChosenGroup(vm: SetupViewModel, saved: Secrets, change: () -> Unit) = WhiteCard {
    val group = vm.chosen
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        val title = group?.title ?: saved.chatTitle
        Avatar(title, 64.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Снимки идут в группу", color = Palette.Slate, style = MaterialTheme.typography.bodyMedium)
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
        }
    }
    if (group != null) Privacy(group)
    Result(vm, Step.GROUP)
    SkyButton("Проверить связь", vm::check, Modifier.fillMaxWidth(), R.drawable.ic_send, busy = vm.busy == Step.CHECK)
    Result(vm, Step.CHECK)
    SoftButton("Выбрать другую группу", change, Modifier.fillMaxWidth())
}

/** Кто увидит снимки. */
@Composable
private fun Privacy(group: Group) {
    val color = if (group.open) tones.bad else tones.good
    val text = when {
        group.open -> "Группа открытая: её может найти и посмотреть кто угодно."
        group.members == 1 -> "Группа закрытая. В ней только вы."
        group.members > 1 -> "Группа закрытая. Снимки видят только её участники: ${group.members}."
        else -> "Группа закрытая. Посторонние её не видят."
    }
    Row(
        Modifier.fillMaxWidth().background(color.copy(alpha = 0.10f), RoundedCornerShape(16.dp)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(if (group.open) R.drawable.ic_warning else R.drawable.ic_lock), null, Modifier.size(22.dp), color)
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ChooseGroup(vm: SetupViewModel, saved: Secrets, busy: Boolean, keep: () -> Unit) {
    StepCard(R.drawable.ic_lock, "Новая закрытая группа") {
        Explain("Посторонние её не найдут, и кроме вас в ней никого не будет.")
        var title by rememberSaveable { mutableStateOf("Рабочие фото") }
        Field("Название", title, { title = it }, KeyboardType.Text)
        SkyButton("Создать группу", { vm.createGroup(title) }, Modifier.fillMaxWidth(), enabled = title.isNotBlank(), busy = busy)
        Result(vm, Step.GROUP)
    }
    val groups = vm.groups
    if (groups == null || groups.isNotEmpty()) {
        StepCard(R.drawable.ic_group, "Или одна из ваших") {
            if (groups == null) Waiting()
            groups?.forEach { group -> GroupRow(group, enabled = !busy) { vm.choose(group) } }
        }
    }
    if (saved.chatId != null) SoftButton("Оставить «${saved.chatTitle}»", keep, Modifier.fillMaxWidth())
}

@Composable
private fun GroupRow(group: Group, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Palette.Mist)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Avatar(group.title, 44.dp)
    Column(Modifier.weight(1f)) {
        Text(group.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        Text(
            if (group.open) "открытая, видна всем" else "закрытая",
            color = if (group.open) tones.bad else Palette.Slate,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Icon(painterResource(R.drawable.ic_chevron), null, tint = Palette.Slate)
}

@Composable
private fun Avatar(title: String, side: Dp) = Box(
    Modifier.size(side).background(Palette.skyButton, CircleShape),
    Alignment.Center,
) {
    val letter = title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
    Text(letter, color = Color.White, style = if (side > 50.dp) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
}

@Composable
private fun GalleryCard() = StepCard(R.drawable.ic_gallery, "Чтобы снимки не попали в галерею") {
    Explain("Это приложение в галерею ничего не кладёт. Но туда умеет сохранять сам Telegram, когда показывает вам группу.")
    Explain("Откройте в Telegram: Настройки → Данные и память → Сохранять в галерее. Напротив групп должно быть выключено.")
}

@Composable
private fun StepCard(icon: Int, title: String, content: @Composable ColumnScope.() -> Unit) = WhiteCard {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(icon, Palette.SkyDeep)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
    }
    content()
}

/** Пройденный шаг: сжат в одну строку. */
@Composable
private fun DoneCard(title: String, value: String, action: String, onAction: (() -> Unit)?) = WhiteCard {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(R.drawable.ic_check, tones.good)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (value.isNotBlank()) {
                Text(value, color = Palette.Slate, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (onAction != null) TextAction(action, onClick = onAction)
    }
}

@Composable
private fun Explain(text: String) = Text(text, color = Palette.Slate, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Waiting() = Box(Modifier.fillMaxWidth().padding(8.dp), Alignment.Center) {
    CircularProgressIndicator(Modifier.size(30.dp), Palette.SkyDeep, strokeWidth = 3.dp)
}

/** Пояснение, одно поле и кнопка. Введённое нигде не сохраняется. */
@Composable
private fun OneField(
    text: String,
    label: String,
    keyboard: KeyboardType,
    button: String,
    busy: Boolean,
    onDone: (String) -> Unit,
) {
    var value by remember(label) { mutableStateOf("") }
    Explain(text)
    Field(label, value, { value = it }, keyboard) { if (value.isNotBlank() && !busy) onDone(value) }
    SkyButton(button, { onDone(value) }, Modifier.fillMaxWidth(), enabled = value.isNotBlank(), busy = busy)
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    keyboard: KeyboardType,
    onDone: (() -> Unit)? = null,
) {
    // Строка приходит снаружи, а место курсора помнит само поле.
    var cursor by remember { mutableStateOf(TextRange(value.length)) }
    val shown = TextFieldValue(value, if (cursor.max <= value.length) cursor else TextRange(value.length))
    SoftField(
        value = shown,
        onChange = {
            cursor = it.selection
            onChange(it.text)
        },
        label = label,
        secret = keyboard == KeyboardType.Password,
        options = KeyboardOptions(
            keyboardType = keyboard,
            imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done,
        ),
        actions = KeyboardActions(onDone = { onDone?.invoke() }),
    )
}

/**
 * Поле для api_hash: его набирают вручную, поэтому знаки показаны по четыре и видно, сколько осталось.
 * Клавиатуре поле представляется паролем, чтобы она не запоминала и не подсказывала ключ.
 */
@Composable
private fun HashField(hash: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    var cursor by remember { mutableStateOf(TextRange(hash.length)) }
    // Счётчик под полем не должен прятаться за клавиатурой.
    val whole = remember { BringIntoViewRequester() }
    LaunchedEffect(hash) { if (hash.isNotEmpty()) whole.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(whole), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SoftField(
            value = TextFieldValue(hash, if (cursor.max <= hash.length) cursor else TextRange(hash.length)),
            onChange = {
                val clean = cleanHash(it.text)
                // Отброшенные знаки не должны сдвигать курсор.
                cursor = TextRange(cleanHash(it.text.take(it.selection.end)).length)
                onChange(clean)
                // Поле в две строки, поэтому клавиша «Ввод» присылает перенос строки.
                if ('\n' in it.text && clean.length == API_HASH_LENGTH) onDone()
            },
            label = "api_hash",
            lines = 2,
            looks = Fours,
            options = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            actions = KeyboardActions(onDone = { if (hash.length == API_HASH_LENGTH) onDone() }),
        )
        val full = hash.length == API_HASH_LENGTH
        Text(
            if (full) "Все 32 знака на месте." else "Набрано ${hash.length} из 32. Бывают только цифры и буквы a, b, c, d, e, f.",
            Modifier.padding(horizontal = 6.dp),
            color = if (full) tones.good else Palette.Slate,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Показывает текст группами по четыре знака. Сам текст остаётся без пробелов. */
private object Fours : VisualTransformation {
    override fun filter(text: AnnotatedString) = TransformedText(
        AnnotatedString(text.text.chunked(4).joinToString(" ")),
        object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = if (offset == 0) 0 else offset + (offset - 1) / 4
            override fun transformedToOriginal(offset: Int) = offset - offset / 5
        },
    )
}

/** Поле ввода на мягкой голубой подложке. */
@Composable
fun SoftField(
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    lines: Int = 1,
    looks: VisualTransformation = VisualTransformation.None,
    options: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
) {
    val shape = RoundedCornerShape(18.dp)
    val touch = remember { MutableInteractionSource() }
    val focused by touch.collectIsFocusedAsState()
    val edge by animateColorAsState(if (focused) Palette.Sky else Color.Transparent, label = "рамка")
    var visible by remember { mutableStateOf(false) }
    TextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().border(2.dp, edge, shape),
        label = { Text(label) },
        singleLine = lines == 1,
        maxLines = lines,
        textStyle = MaterialTheme.typography.bodyLarge,
        visualTransformation = if (secret && !visible) PasswordVisualTransformation() else looks,
        keyboardOptions = options,
        keyboardActions = actions,
        interactionSource = touch,
        shape = shape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Palette.Mist,
            unfocusedContainerColor = Palette.Mist,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        trailingIcon = if (!secret) null else {
            { TextAction(if (visible) "Скрыть" else "Показать") { visible = !visible } }
        },
    )
}

@Composable
private fun Result(vm: SetupViewModel, step: Step) {
    val note = vm.note?.takeIf { it.step == step } ?: return
    Text(note.text, color = if (note.good) tones.good else tones.bad, style = MaterialTheme.typography.bodyMedium)
}

private fun Context.clipboardText(): String =
    getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()

private fun Context.openLink(link: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (_: ActivityNotFoundException) {
        // На телефоне нет браузера.
    }
}
