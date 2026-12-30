package com.voxglass.app.ime

import kotlin.math.roundToInt

enum class KeyboardLanguage(val code: String, val badge: String, val spaceLabel: String) {
    RU("ru", "RU", "Русский"),
    EN("en", "EN", "English");

    fun toggled(): KeyboardLanguage = if (this == RU) EN else RU

    companion object {
        fun fromCode(code: String?): KeyboardLanguage = if (code == "en") EN else RU
    }
}

enum class KeyboardPage {
    LETTERS,
    SYMBOLS_1,
    SYMBOLS_2,
    NUMPAD
}

enum class ShiftState {
    OFF,
    ONCE,
    CAPS_LOCK
}

enum class EnterAction {
    RETURN,
    DONE,
    GO,
    SEARCH,
    SEND,
    NEXT,
    PREVIOUS
}

enum class KeyType {
    CHAR,
    SPACE,
    BACKSPACE,
    SHIFT,
    ENTER,
    SYMBOLS_1,
    SYMBOLS_2,
    LETTERS,
    LANG_SWITCH,
    COMMA,
    PERIOD,
    SPACER
}

data class KeyDef(
    val id: String,
    val label: String,
    val output: String = label,
    val type: KeyType = KeyType.CHAR,
    val weight: Float = 1f,
    val altChars: List<String> = emptyList(),
    val hint: String? = null,
    val isAccent: Boolean = false,
    val isFunctional: Boolean = false
)

/**
 * Exact portrait proportions matching the user's keyboard reference photo (473x1024 -> ~411dp width):
 * Toolbar 45dp + top 8dp + number 36dp + 4 main rows x 45dp + 4 gaps x 11dp + bottom 8dp = 321dp.
 */
data class KeyboardGeometry(
    val toolbarHeightDp: Float,
    val topPadDp: Float,
    val bottomPadDp: Float,
    val numberRowHeightDp: Float,
    val mainRowHeightDp: Float,
    val rowGapDp: Float,
    val sideMarginDp: Float,
    val keyGapDp: Float,
    val keyCornerRadiusDp: Float,
    val showNumberRow: Boolean,
    val mainRowCount: Int
) {
    val keysAreaHeightDp: Float
        get() {
            val numberPart = if (showNumberRow) numberRowHeightDp + rowGapDp else 0f
            val mainPart = mainRowCount * mainRowHeightDp + (mainRowCount - 1).coerceAtLeast(0) * rowGapDp
            return topPadDp + numberPart + mainPart + bottomPadDp
        }

    val totalHeightDp: Float
        get() = toolbarHeightDp + keysAreaHeightDp

    companion object {
        fun compute(
            showNumberRow: Boolean,
            heightPreset: KeyboardHeightPreset,
            isLandscape: Boolean,
            mainRowCount: Int = 4
        ): KeyboardGeometry {
            val scale = heightPreset.scale
            return if (isLandscape) {
                KeyboardGeometry(
                    toolbarHeightDp = 38f,
                    topPadDp = 4f,
                    bottomPadDp = 4f,
                    numberRowHeightDp = (28f * scale).roundToInt().toFloat(),
                    mainRowHeightDp = (31f * scale).roundToInt().toFloat(),
                    rowGapDp = 5f,
                    sideMarginDp = 6f,
                    keyGapDp = 3.5f,
                    keyCornerRadiusDp = 8f,
                    showNumberRow = showNumberRow,
                    mainRowCount = mainRowCount
                )
            } else {
                KeyboardGeometry(
                    toolbarHeightDp = 45f,
                    topPadDp = 8f,
                    bottomPadDp = 8f,
                    numberRowHeightDp = 36f * scale,
                    mainRowHeightDp = 45f * scale,
                    rowGapDp = 11f * scale,
                    sideMarginDp = 4f,
                    keyGapDp = 3.5f,
                    keyCornerRadiusDp = 9f,
                    showNumberRow = showNumberRow,
                    mainRowCount = mainRowCount
                )
            }
        }
    }
}

object KeyboardLayouts {
    private val numberAlts = mapOf(
        "1" to listOf("¹", "½", "⅓", "¼", "⅛"),
        "2" to listOf("²", "⅔"),
        "3" to listOf("³", "¾"),
        "4" to listOf("⁴"),
        "5" to listOf("⁵", "‰"),
        "6" to listOf("⁶"),
        "7" to listOf("⁷"),
        "8" to listOf("⁸", "∞"),
        "9" to listOf("⁹"),
        "0" to listOf("°", "∅", "⁰")
    )

    private val enAlts = mapOf(
        "a" to listOf("á", "à", "â", "ä", "ã", "å", "@"),
        "c" to listOf("ç", "©"),
        "e" to listOf("é", "è", "ê", "ë", "€"),
        "i" to listOf("í", "ì", "î", "ï"),
        "n" to listOf("ñ"),
        "o" to listOf("ó", "ò", "ô", "ö", "õ"),
        "r" to listOf("®"),
        "s" to listOf("ß", "$"),
        "t" to listOf("™"),
        "u" to listOf("ú", "ù", "û", "ü")
    )

    private val ruAlts = mapOf(
        "е" to listOf("ё"),
        "ь" to listOf("ъ"),
        "и" to listOf("й"),
        "г" to listOf("ґ"),
        "з" to listOf("3"),
        "х" to listOf("[", "]"),
        "ж" to listOf(";"),
        "э" to listOf("'", "\"")
    )

    fun numberRow(): List<KeyDef> = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { d ->
        KeyDef(
            id = "num_$d",
            label = d,
            output = d,
            type = KeyType.CHAR,
            weight = 1f,
            altChars = numberAlts[d].orEmpty()
        )
    }

    fun buildRows(
        language: KeyboardLanguage,
        page: KeyboardPage,
        showNumberRow: Boolean,
        separateYoKey: Boolean,
        shiftState: ShiftState,
        enterAction: EnterAction,
        isUrlField: Boolean = false,
        isEmailField: Boolean = false
    ): List<List<KeyDef>> {
        if (page == KeyboardPage.NUMPAD) return buildNumpadRows(enterAction)

        val rows = mutableListOf<List<KeyDef>>()
        if (showNumberRow && page == KeyboardPage.LETTERS) {
            rows.add(numberRow())
        }

        val upper = shiftState != ShiftState.OFF

        when (page) {
            KeyboardPage.LETTERS -> {
                if (language == KeyboardLanguage.RU) {
                    val r1 = if (separateYoKey) {
                        listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х", "ё")
                    } else {
                        listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х")
                    }
                    rows.add(r1.map { ch ->
                        val label = if (upper) ch.uppercase() else ch
                        val hint = when {
                            !separateYoKey && ch == "е" -> if (upper) "Ё" else "ё"
                            else -> null
                        }
                        KeyDef(
                            id = "ru_$ch",
                            label = label,
                            output = label,
                            altChars = if (!separateYoKey && ch == "е") listOf(if (upper) "Ё" else "ё") else ruAlts[ch].orEmpty().map { if (upper) it.uppercase() else it },
                            hint = hint
                        )
                    })
                    val r2 = listOf("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э")
                    rows.add(r2.map { ch ->
                        val label = if (upper) ch.uppercase() else ch
                        KeyDef(
                            id = "ru_$ch",
                            label = label,
                            output = label,
                            altChars = ruAlts[ch].orEmpty().map { if (upper) it.uppercase() else it }
                        )
                    })
                    val r3Letters = listOf("я", "ч", "с", "м", "и", "т", "ь", "б", "ю").map { ch ->
                        val label = if (upper) ch.uppercase() else ch
                        val hint = if (ch == "ь") (if (upper) "Ъ" else "ъ") else null
                        KeyDef(
                            id = "ru_$ch",
                            label = label,
                            output = label,
                            altChars = ruAlts[ch].orEmpty().map { if (upper) it.uppercase() else it },
                            hint = hint
                        )
                    }
                    rows.add(
                        buildList {
                            add(KeyDef(id = "shift", label = "", type = KeyType.SHIFT, weight = 1.32f, isFunctional = true))
                            addAll(r3Letters)
                            add(KeyDef(id = "backspace", label = "", type = KeyType.BACKSPACE, weight = 1.32f, isFunctional = true))
                        }
                    )
                } else {
                    val r1 = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")
                    rows.add(r1.map { ch ->
                        val label = if (upper) ch.uppercase() else ch
                        KeyDef(
                            id = "en_$ch",
                            label = label,
                            output = label,
                            altChars = enAlts[ch].orEmpty().map { if (upper) it.uppercase() else it }
                        )
                    })
                    val r2 = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l")
                    rows.add(
                        buildList {
                            add(KeyDef(id = "sp_l", label = "", type = KeyType.SPACER, weight = 0.45f))
                            r2.forEach { ch ->
                                val label = if (upper) ch.uppercase() else ch
                                add(
                                    KeyDef(
                                        id = "en_$ch",
                                        label = label,
                                        output = label,
                                        altChars = enAlts[ch].orEmpty().map { if (upper) it.uppercase() else it }
                                    )
                                )
                            }
                            add(KeyDef(id = "sp_r", label = "", type = KeyType.SPACER, weight = 0.45f))
                        }
                    )
                    val r3Letters = listOf("z", "x", "c", "v", "b", "n", "m").map { ch ->
                        val label = if (upper) ch.uppercase() else ch
                        KeyDef(
                            id = "en_$ch",
                            label = label,
                            output = label,
                            altChars = enAlts[ch].orEmpty().map { if (upper) it.uppercase() else it }
                        )
                    }
                    rows.add(
                        buildList {
                            add(KeyDef(id = "shift", label = "", type = KeyType.SHIFT, weight = 1.48f, isFunctional = true))
                            addAll(r3Letters)
                            add(KeyDef(id = "backspace", label = "", type = KeyType.BACKSPACE, weight = 1.48f, isFunctional = true))
                        }
                    )
                }
                rows.add(buildBottomRow(language, page, enterAction, isUrlField, isEmailField))
            }

            KeyboardPage.SYMBOLS_1 -> {
                if (showNumberRow) {
                    rows.add(numberRow())
                }
                rows.add(listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/").map {
                    KeyDef(
                        id = "s1_$it",
                        label = it,
                        output = it,
                        altChars = when (it) {
                            "$" -> listOf("₽", "€", "£", "¥", "¢")
                            "-" -> listOf("–", "—", "·")
                            "+" -> listOf("±")
                            "/" -> listOf("\\")
                            "(" -> listOf("[", "{", "<")
                            ")" -> listOf("]", "}", ">")
                            else -> emptyList()
                        }
                    )
                })
                rows.add(listOf("%", "«", "»", "„", "“", "[", "]", "{", "}", "\\").map {
                    KeyDef(
                        id = "s1x_$it",
                        label = it,
                        output = it,
                        altChars = if (it == "%") listOf("‰") else emptyList()
                    )
                })
                rows.add(
                    buildList {
                        add(KeyDef(id = "to_s2", label = "=\\<", type = KeyType.SYMBOLS_2, weight = 1.38f, isFunctional = true))
                        listOf("*", "\"", "'", ":", ";", "!", "?").forEach {
                            add(
                                KeyDef(
                                    id = "s1_$it",
                                    label = it,
                                    output = it,
                                    altChars = when (it) {
                                        "\"" -> listOf("«", "»", "„", "“")
                                        "'" -> listOf("`", "’", "‘")
                                        "!" -> listOf("¡")
                                        "?" -> listOf("¿")
                                        "*" -> listOf("×", "†", "★")
                                        else -> emptyList()
                                    }
                                )
                            )
                        }
                        add(KeyDef(id = "backspace", label = "", type = KeyType.BACKSPACE, weight = 1.38f, isFunctional = true))
                    }
                )
                rows.add(buildBottomRow(language, page, enterAction, isUrlField, isEmailField))
            }

            KeyboardPage.SYMBOLS_2 -> {
                if (showNumberRow) {
                    rows.add(numberRow())
                }
                rows.add(listOf("~", "`", "|", "•", "√", "π", "÷", "×", "§", "Δ").map {
                    KeyDef(id = "s2_$it", label = it, output = it)
                })
                rows.add(listOf("₽", "€", "£", "¥", "^", "°", "=", "№", "<", ">").map {
                    KeyDef(
                        id = "s2_$it",
                        label = it,
                        output = it,
                        altChars = when (it) {
                            "=" -> listOf("≠", "≈", "≤", "≥")
                            "₽" -> listOf("$", "¢", "₸")
                            else -> emptyList()
                        }
                    )
                })
                rows.add(
                    buildList {
                        add(KeyDef(id = "to_s1", label = "?123", type = KeyType.SYMBOLS_1, weight = 1.38f, isFunctional = true))
                        listOf("%", "©", "®", "™", "✓", "—", "…").forEach {
                            add(
                                KeyDef(
                                    id = "s2_$it",
                                    label = it,
                                    output = it,
                                    altChars = if (it == "%") listOf("‰") else emptyList()
                                )
                            )
                        }
                        add(KeyDef(id = "backspace", label = "", type = KeyType.BACKSPACE, weight = 1.38f, isFunctional = true))
                    }
                )
                rows.add(buildBottomRow(language, page, enterAction, isUrlField, isEmailField))
            }

            KeyboardPage.NUMPAD -> Unit
        }
        return rows
    }

    private fun buildBottomRow(
        language: KeyboardLanguage,
        page: KeyboardPage,
        enterAction: EnterAction,
        isUrlField: Boolean,
        isEmailField: Boolean
    ): List<KeyDef> {
        val leftSwitch = if (page == KeyboardPage.LETTERS) {
            KeyDef(id = "to_s1", label = "?123", type = KeyType.SYMBOLS_1, weight = 1.36f, isFunctional = true)
        } else {
            KeyDef(id = "to_abc", label = if (language == KeyboardLanguage.RU) "АБВ" else "ABC", type = KeyType.LETTERS, weight = 1.36f, isFunctional = true)
        }
        val commaKey = when {
            isUrlField -> KeyDef(id = "slash", label = "/", output = "/", type = KeyType.CHAR, weight = 0.86f, altChars = listOf(":", "-", "_", "?"))
            isEmailField -> KeyDef(id = "at", label = "@", output = "@", type = KeyType.CHAR, weight = 0.86f, altChars = listOf("_", "-", "."))
            else -> KeyDef(id = "comma", label = ",", output = ",", type = KeyType.COMMA, weight = 0.86f, altChars = listOf("!", "?", ";", ":"), isFunctional = false)
        }
        val periodAlts = when {
            isUrlField -> listOf(".com", ".ru", ".org", ".net", "/")
            isEmailField -> listOf(".com", ".ru", "@gmail.com", "@yandex.ru", "@mail.ru")
            else -> listOf(",", "!", "?", ":", ";", "-", "…")
        }
        return listOf(
            leftSwitch,
            commaKey,
            KeyDef(id = "lang_switch", label = "", type = KeyType.LANG_SWITCH, weight = 0.92f, isFunctional = true),
            KeyDef(id = "space", label = language.spaceLabel, output = " ", type = KeyType.SPACE, weight = 4.55f),
            KeyDef(id = "period", label = ".", output = ".", type = KeyType.PERIOD, weight = 0.86f, altChars = periodAlts),
            KeyDef(id = "enter", label = enterLabel(enterAction), type = KeyType.ENTER, weight = 1.45f, isAccent = true, isFunctional = true)
        )
    }

    private fun buildNumpadRows(enterAction: EnterAction): List<List<KeyDef>> = listOf(
        listOf(
            KeyDef("np_1", "1"), KeyDef("np_2", "2"), KeyDef("np_3", "3"),
            KeyDef("np_dash", "-", isFunctional = true)
        ),
        listOf(
            KeyDef("np_4", "4"), KeyDef("np_5", "5"), KeyDef("np_6", "6"),
            KeyDef("np_plus", "+", isFunctional = true)
        ),
        listOf(
            KeyDef("np_7", "7"), KeyDef("np_8", "8"), KeyDef("np_9", "9"),
            KeyDef("backspace", "", type = KeyType.BACKSPACE, isFunctional = true)
        ),
        listOf(
            KeyDef("np_star", "*", isFunctional = true),
            KeyDef("np_0", "0", altChars = listOf("+")),
            KeyDef("np_dot", ".", altChars = listOf(",")),
            KeyDef("enter", enterLabel(enterAction), type = KeyType.ENTER, isAccent = true, isFunctional = true)
        )
    )

    private fun enterLabel(action: EnterAction): String = when (action) {
        EnterAction.SEARCH -> "Q"
        EnterAction.NEXT -> "→"
        EnterAction.PREVIOUS -> "←"
        EnterAction.GO -> "→"
        EnterAction.DONE -> "✓"
        EnterAction.SEND -> "➤"
        EnterAction.RETURN -> "↵"
    }
}
