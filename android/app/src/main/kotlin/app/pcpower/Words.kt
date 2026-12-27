package app.pcpower

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources

/**
 * 화면에 보이는 글. 한국어 문장이 열쇠이고, 다른 언어는 i18n 폴더의 파일(예: en.tsv)에 모아 둔다. PC 프로그램과 같은 파일을 쓴다.
 * 언어를 추가하려면 파일을 만들고 [LANGUAGES]에 적는다.
 */
object Words {
    val LANGUAGES = listOf("auto", "ko", "en")
    fun label(language: String) = when (language) { "ko" -> "한국어"; "en" -> "English"; else -> L("기기 설정 따르기") }

    /** 지금 쓰는 언어. ko 또는 번역 파일의 이름 */
    @Volatile var now = "ko"
        private set
    @Volatile private var table: Map<String, String> = emptyMap()

    /** 기기 언어의 번역이 없으면 영어로 보여 준다. */
    fun use(context: Context, choice: String) {
        val wanted = if (choice == "auto") Resources.getSystem().configuration.locales[0].language else choice
        val language = if (wanted in LANGUAGES) wanted else "en"
        now = language
        table = read(context, language)
    }

    private fun read(context: Context, language: String): Map<String, String> = if (language == "ko") emptyMap() else context.assets.open("$language.tsv").bufferedReader().useLines { lines ->
        lines.map { it.split('\t') }.filter { it.size == 2 }.associate { (k, v) -> k.replace("\\n", "\n") to v.replace("\\n", "\n") }
    }

    /** 앱의 언어와 상관없이 그 언어의 글로 바꾼다. */
    fun inLanguage(context: Context, language: String, text: String) = if (language == now) find(text) else read(context, language)[text] ?: text

    fun find(text: String): String = table[text]
        // "설명: 자세한 오류"처럼 뒤에 오류 내용이 붙은 글
        ?: table[text.substringBefore(": ")]?.takeIf { ": " in text }?.let { it + ": " + text.substringAfter(": ") }
        // 같은 한국어가 자리에 따라 다르게 번역되면 뒤에 "#자리"를 붙인다.
        ?: text.substringBefore('#')

    val THEMES = listOf("auto", "light", "dark")
    fun themeLabel(theme: String) = when (theme) { "light" -> L("밝게"); "dark" -> L("어둡게"); else -> L("기기 설정 따르기") }

    /** 고른 화면 모드. 기기 설정을 따르면 null */
    fun night(base: Configuration, theme: String): Configuration? = if (theme == "auto") null else Configuration().apply {
        uiMode = (base.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or if (theme == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    }
}

/** 앱 이름. 언어와 상관없이 같다. */
const val NAME = "WakeRidge"

fun L(text: String, vararg args: Any): String = args.foldIndexed(Words.find(text)) { i, t, a -> t.replace("{$i}", a.toString()) }

/** 여기서 바꾸지 않고, 보여 주는 쪽에서 그 기기의 언어로 바꿀 글 */
fun K(text: String) = text
