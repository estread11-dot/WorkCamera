package com.workcamera.app.telegram

import com.workcamera.app.BuildConfig

fun telegramTransport(): TdTransport = if (BuildConfig.DEMO) DemoTelegram() else TdLibrary
