package app.pcpower

import android.content.Context

/** 함께 넣은 오픈소스의 저작권 글. shared/licenses.txt는 shared/licenses.py로 만든다. */
object Notices {
    class Item(val name: String, val kind: String, val read: () -> String) {
        operator fun component1() = name
        operator fun component2() = kind
        operator fun component3() = read
    }

    fun all(context: Context): List<Item> = context.assets.open("licenses.txt").bufferedReader().readText().split("\n=====").filter { it.isNotBlank() }.map { part ->
        val (name, kind) = part.trimStart('=').lineSequence().first().trim().split(" | ")
        Item(name, kind) { part.substringAfter('\n').trim() }
    }
}
