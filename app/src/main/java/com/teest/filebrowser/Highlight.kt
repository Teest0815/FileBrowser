package com.teest.filebrowser

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import java.io.File

class CodeColors(val keyword: Color, val string: Color, val comment: Color, val number: Color, val type: Color, val tag: Color) {
    companion object {
        val Light = CodeColors(Color(0xFF0033B3), Color(0xFF067D17), Color(0xFF8C8C8C), Color(0xFF1750EB), Color(0xFF871094), Color(0xFF0033B3))
        val Dark = CodeColors(Color(0xFFCC7832), Color(0xFF6A8759), Color(0xFF808080), Color(0xFF6897BB), Color(0xFFB09DDB), Color(0xFFE8BF6A))
    }
}

class Lang(
    val kw: Set<String>,
    val line: List<String> = emptyList(),
    val block: Pair<String, String>? = null,
    val quotes: String = "\"'",
    val ci: Boolean = false,
    val triple: Boolean = false,
)

private fun kws(s: String) = s.split(' ').filter { it.isNotEmpty() }.toSet()

private val CLIKE = "if else for while do switch case default break continue return goto sizeof typedef struct union enum static const extern volatile register inline void int long short char float double signed unsigned auto"
private val OOP = "class interface new this super public private protected abstract final try catch finally throw throws import package namespace using virtual override template typename operator delete true false null nullptr"

private val langs: Map<String, Lang> by lazy {
    val c = Lang(kws("$CLIKE $OOP bool include define ifdef ifndef endif pragma"), listOf("//"), "/*" to "*/")
    val java = Lang(kws("$CLIKE $OOP extends implements instanceof synchronized native transient strictfp boolean byte var record sealed permits"), listOf("//"), "/*" to "*/")
    val js = Lang(kws("var let const function return if else for while do switch case default break continue new this class extends super import export from as async await try catch finally throw typeof instanceof in of delete void yield true false null undefined interface type enum implements public private protected readonly static abstract declare namespace"), listOf("//"), "/*" to "*/", "\"'`")
    val kotlin = Lang(kws("fun val var class object interface when if else for while do return break continue in is as try catch finally throw import package override open abstract sealed data enum companion private public protected internal inline suspend lateinit by init constructor typealias true false null this super const vararg"), listOf("//"), "/*" to "*/", triple = true)
    val swift = Lang(kws("func let var class struct enum protocol extension import if else guard switch case default for while repeat return break continue in is as try catch throw throws defer init deinit self super nil true false static public private fileprivate internal open override final lazy weak unowned where async await some any"), listOf("//"), "/*" to "*/")
    val shell = Lang(kws("if then else elif fi for while until do done case esac in function select return exit break continue local export readonly declare unset source alias echo cd set shift trap eval exec test true false"), listOf("#"))
    val py = Lang(kws("def class if elif else for while break continue return import from as try except finally raise with lambda pass yield global nonlocal assert del in is not and or None True False async await self match case"), listOf("#"), null, "\"'", triple = true)
    val sql = Lang(kws("select from where insert into values update set delete create table drop alter add index view join inner outer left right full on group by order having limit offset union all distinct as and or not null is in like between exists case when then else end primary key foreign references default unique constraint database begin commit rollback int integer varchar text date timestamp boolean count sum avg min max asc desc"), listOf("--"), "/*" to "*/", "\"'", ci = true)
    val lua = Lang(kws("and break do else elseif end false for function goto if in local nil not or repeat return then true until while self"), listOf("--"), "--[[" to "]]")
    val php = Lang(kws("$OOP function echo print if else elseif for foreach while do switch case default break continue return require include require_once include_once as extends implements abstract final static const var global array isset unset empty die exit namespace use trait instanceof fn match"), listOf("//", "#"), "/*" to "*/")
    val r = Lang(kws("if else for while repeat break next function return TRUE FALSE NULL NA NA_integer_ NA_real_ Inf NaN in library require"), listOf("#"))
    val ps = Lang(kws("function param if else elseif foreach for while do switch case default break continue return try catch finally throw begin process end in class using import-module true false null"), listOf("#"), "<#" to "#>", ci = true)
    val vb = Lang(kws("dim as sub function end if then else elseif for each next while wend do loop select case class module imports public private protected friend shared static const return exit try catch finally throw new nothing true false and or not byval byref integer string boolean double long object me mybase inherits implements property get set with"), listOf("'"), null, "\"", ci = true)
    val objc = Lang(kws("$CLIKE $OOP @interface @implementation @end @property @protocol @class @selector @synthesize @autoreleasepool id nil self super YES NO BOOL SEL IBOutlet IBAction nonatomic strong weak copy readonly retain assign atomic"), listOf("//"), "/*" to "*/")
    val cs = Lang(kws("$CLIKE $OOP bool byte string object var dynamic readonly sealed partial async await yield get set value in out ref params is as lock event delegate foreach checked unchecked base internal"), listOf("//"), "/*" to "*/")
    val css = Lang(kws("important media import charset font-face keyframes supports"), emptyList(), "/*" to "*/")
    val yaml = Lang(kws("true false null yes no on off"), listOf("#"))
    val json = Lang(kws("true false null"), emptyList(), null, "\"")
    val make = Lang(kws("ifeq ifneq ifdef ifndef else endif include define endef export override"), listOf("#"))
    val gradle = Lang(kws("def if else for while return new class import package plugins apply plugin task dependencies repositories implementation api compileOnly testImplementation android buildscript true false null id version"), listOf("//"), "/*" to "*/")
    val go = Lang(kws("package import func var const type struct interface map chan go select defer return if else for range switch case default break continue fallthrough goto true false nil iota string int bool byte rune error"), listOf("//"), "/*" to "*/", "\"'`")
    val rust = Lang(kws("fn let mut const static struct enum impl trait pub use mod crate self super as if else match for while loop break continue return where type dyn ref move async await unsafe true false Self Some None Ok Err Box Vec String"), listOf("//"), "/*" to "*/")
    val ruby = Lang(kws("def class module end if elsif else unless case when while until for in do begin rescue ensure raise return yield self super nil true false require require_relative attr_accessor attr_reader attr_writer puts and or not then"), listOf("#"))
    val dart = Lang(kws("$CLIKE $OOP var final late required async await yield extends implements with mixin factory get set dynamic is as in on part library export show hide"), listOf("//"), "/*" to "*/")
    val toml = Lang(kws("true false"), listOf("#"))
    val ini = Lang(emptySet(), listOf("#", ";"))
    val bat = Lang(kws("echo set if else for in do goto call exit rem not exist errorlevel pause setlocal endlocal start"), listOf("::", "REM ", "rem "), null, "\"", ci = true)
    val perl = Lang(kws("my our local sub if elsif else unless while until for foreach return last next package use require print die and or not eq ne lt gt le ge"), listOf("#"))
    val ts = js
    mapOf(
        "c" to c, "h" to c, "cpp" to c, "cc" to c, "cxx" to c, "hpp" to c, "hh" to c,
        "java" to java, "js" to js, "mjs" to js, "cjs" to js, "jsx" to js, "ts" to ts, "tsx" to ts,
        "kt" to kotlin, "kts" to kotlin, "swift" to swift,
        "sh" to shell, "bash" to shell, "zsh" to shell, "py" to py, "sql" to sql, "lua" to lua, "php" to php,
        "r" to r, "ps1" to ps, "psm1" to ps, "vb" to vb, "m" to objc, "mm" to objc, "cs" to cs, "css" to css, "scss" to css,
        "yaml" to yaml, "yml" to yaml, "json" to json, "mk" to make, "makefile" to make, "gradle" to gradle,
        "go" to go, "rs" to rust, "rb" to ruby, "dart" to dart, "toml" to toml, "ini" to ini, "properties" to ini,
        "bat" to bat, "cmd" to bat, "pl" to perl,
    )
}

/** Syntax language for a file, or null if it should be shown as plain text. */
fun langFor(f: File): Lang? = langs[f.ext] ?: if (f.name.equals("Makefile", true)) langs["mk"] else null

fun isMarkup(f: File) = f.ext in setOf("xml", "plist", "svg", "html", "htm", "xhtml", "xsl", "xsd", "fxml", "iml", "csproj", "pom")
fun isMarkdown(f: File) = f.ext in setOf("md", "markdown")

const val HIGHLIGHT_LIMIT = 400_000

fun highlightCode(src: String, lang: Lang, c: CodeColors): AnnotatedString = buildAnnotatedString {
    append(src)
    val n = src.length
    var i = 0
    fun span(col: Color, s: Int, e: Int) = addStyle(SpanStyle(color = col), s, e)
    while (i < n) {
        val ch = src[i]
        val bl = lang.block
        if (bl != null && src.startsWith(bl.first, i)) {
            val end = src.indexOf(bl.second, i + bl.first.length).let { if (it < 0) n else it + bl.second.length }
            span(c.comment, i, end); i = end; continue
        }
        if (lang.line.any { src.startsWith(it, i) }) {
            val end = src.indexOf('\n', i).let { if (it < 0) n else it }
            span(c.comment, i, end); i = end; continue
        }
        if (lang.quotes.indexOf(ch) >= 0) {
            var end: Int
            if (lang.triple && src.startsWith("$ch$ch$ch", i)) {
                val t = "$ch$ch$ch"
                end = src.indexOf(t, i + 3).let { if (it < 0) n else it + 3 }
            } else {
                end = i + 1
                while (end < n && src[end] != ch && (src[end] != '\n' || ch == '`')) { if (src[end] == '\\') end++; end++ }
                end = if (end < n && src[end] == ch) end + 1 else minOf(n, end)
            }
            span(c.string, i, end); i = end; continue
        }
        if (ch.isDigit()) {
            var e = i + 1
            while (e < n && (src[e].isLetterOrDigit() || src[e] == '.' || src[e] == '_')) e++
            span(c.number, i, e); i = e; continue
        }
        if (ch.isLetter() || ch == '_' || ch == '@' || ch == '$' || ch == '#') {
            var e = i + 1
            while (e < n && (src[e].isLetterOrDigit() || src[e] == '_' || (src[e] == '-' && lang === langs["css"]))) e++
            val w = src.substring(i, e)
            val key = if (lang.ci) w.lowercase() else w
            when {
                key in lang.kw -> span(c.keyword, i, e)
                w.length > 1 && w[0].isUpperCase() && w.any { it.isLowerCase() } -> span(c.type, i, e)
            }
            i = e; continue
        }
        i++
    }
}

private val tagRe = Regex("<(/?)([A-Za-z_][\\w:.-]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)(/?)>")
private val attrRe = Regex("([\\w:.-]+)(\\s*=\\s*)(\"[^\"]*\"|'[^']*')")

fun highlightXml(src: String, c: CodeColors): AnnotatedString = buildAnnotatedString {
    append(src)
    val n = src.length
    var i = 0
    while (i < n) {
        val lt = src.indexOf('<', i)
        if (lt < 0) break
        if (src.startsWith("<!--", lt)) {
            val e = src.indexOf("-->", lt).let { if (it < 0) n else it + 3 }
            addStyle(SpanStyle(color = c.comment), lt, e); i = e; continue
        }
        val m = tagRe.matchAt(src, lt)
        if (m == null) { i = lt + 1; continue }
        val nameStart = m.groups[2]!!.range.first
        addStyle(SpanStyle(color = c.tag), lt, m.groups[2]!!.range.last + 1)
        if (nameStart > lt + 1 || true) { /* name coloured above */ }
        val attrs = m.groups[3]!!
        for (a in attrRe.findAll(attrs.value)) {
            val base = attrs.range.first + a.range.first
            addStyle(SpanStyle(color = c.type), base, base + a.groups[1]!!.value.length)
            val vs = attrs.range.first + a.groups[3]!!.range.first
            addStyle(SpanStyle(color = c.string), vs, vs + a.groups[3]!!.value.length)
        }
        val endTag = m.range.last
        addStyle(SpanStyle(color = c.tag), endTag, endTag + 1)
        i = endTag + 1
    }
}

fun highlightMarkdown(src: String, c: CodeColors): AnnotatedString = buildAnnotatedString {
    append(src)
    var pos = 0
    var fence = false
    val inline = Regex("`[^`\\n]+`")
    for (line in src.split('\n')) {
        val end = pos + line.length
        val t = line.trimStart()
        when {
            t.startsWith("```") || t.startsWith("~~~") -> { fence = !fence; addStyle(SpanStyle(color = c.comment), pos, end) }
            fence -> addStyle(SpanStyle(color = c.string), pos, end)
            t.startsWith("#") -> addStyle(SpanStyle(color = c.keyword, fontWeight = FontWeight.Bold), pos, end)
            t.startsWith(">") -> addStyle(SpanStyle(color = c.comment), pos, end)
            else -> {
                val bullet = Regex("^\\s*([-*+]|\\d+\\.)\\s").find(line)
                if (bullet != null) addStyle(SpanStyle(color = c.number), pos + bullet.range.first, pos + bullet.range.last)
                for (m in inline.findAll(line)) addStyle(SpanStyle(color = c.string), pos + m.range.first, pos + m.range.last + 1)
            }
        }
        pos = end + 1
    }
}

fun highlightFor(f: File, text: String, dark: Boolean): AnnotatedString {
    if (text.length > HIGHLIGHT_LIMIT) return AnnotatedString(text)
    val c = if (dark) CodeColors.Dark else CodeColors.Light
    return runCatching {
        when {
            isMarkdown(f) -> highlightMarkdown(text, c)
            isMarkup(f) -> highlightXml(text, c)
            else -> langFor(f)?.let { highlightCode(text, it, c) } ?: AnnotatedString(text)
        }
    }.getOrElse { AnnotatedString(text) }
}
