package com.workcamera.app.telegram

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Официальное описание TDLib. Проверяет, что приложение отправляет и ждёт то, что в библиотеке есть:
 * опечатку в имени поля или команды настоящая TDLib молча пропустила бы или отвергла.
 */
object TdScheme {

    private class Entry(val result: String, val fields: Map<String, String>)

    private val functions = HashMap<String, Entry>()
    private val objects = HashMap<String, Entry>()

    init {
        var target = objects
        javaClass.getResourceAsStream("/td_api.tl")!!.reader().forEachLine { line ->
            when {
                line.startsWith("//") || line.isBlank() -> Unit
                line == "---functions---" -> target = functions
                line == "---types---" -> target = objects
                else -> {
                    val (left, result) = line.removeSuffix(";").split(" = ")
                    val words = left.split(" ")
                    target[words[0]] = Entry(result, words.drop(1).filter { ":" in it }.associate { it.substringBefore(':') to it.substringAfter(':') })
                }
            }
        }
    }

    fun checkRequest(request: JsonObject) = checkFields(request, functions[request.type] ?: wrong("нет команды ${request.type}"))

    fun checkUpdate(update: JsonObject) = checkObject(update, "Update", update.type)

    fun checkAnswer(function: String, answer: JsonObject) {
        if (answer.type != "error") checkObject(answer, functions.getValue(function).result, "ответ $function")
    }

    private fun checkObject(value: JsonObject, expected: String, place: String) {
        // В ответах внутри тестов тип вложенного объекта можно не писать, если он единственный.
        val name = value.type.ifEmpty { objects.entries.singleOrNull { it.value.result.equals(expected, ignoreCase = true) }?.key ?: wrong("$place: не указан @type") }
        val entry = objects[name] ?: wrong("$place: нет типа $name")
        if (!name.equals(expected, ignoreCase = true) && entry.result != expected.replaceFirstChar(Char::uppercase)) {
            wrong("$place: $name вместо $expected")
        }
        checkFields(value, entry, name)
    }

    private fun checkFields(value: JsonObject, entry: Entry, name: String = value.type) {
        for ((field, content) in value) {
            if (field.startsWith("@")) continue
            val type = entry.fields[field] ?: wrong("у $name нет поля $field")
            check(content, type, "$name.$field")
        }
    }

    private fun check(value: JsonElement, type: String, place: String) {
        val primitive = value as? JsonPrimitive
        val fits = when (type) {
            "string", "bytes", "int64" -> primitive?.isString == true
            "Bool" -> primitive?.booleanOrNull != null
            "int32", "int53" -> primitive?.isString == false && primitive.longOrNull != null
            "double" -> primitive?.isString == false && primitive.doubleOrNull != null
            else -> true
        }
        if (!fits) wrong("$place: значение $value не подходит к типу $type")
        if (type.startsWith("vector<")) {
            val items = value as? JsonArray ?: wrong("$place: ожидался список")
            items.forEach { check(it, type.removePrefix("vector<").removeSuffix(">"), place) }
        } else if (value is JsonObject) {
            checkObject(value, type, place)
        } else if (primitive != null && primitive !is JsonNull && type !in PRIMITIVES) {
            wrong("$place: ожидался объект $type")
        }
    }

    private fun wrong(text: String): Nothing = throw AssertionError("TDLib: $text")

    private val PRIMITIVES = setOf("string", "bytes", "int64", "Bool", "int32", "int53", "double")
}
