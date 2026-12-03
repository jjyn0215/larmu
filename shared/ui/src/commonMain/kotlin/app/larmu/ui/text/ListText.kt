package app.larmu.ui.text

import androidx.compose.runtime.Composable
import app.larmu.ui.contract.LarmuText

/**
 * [items] as one line in the language's list form (`app.days.join`: ko and en `a, b`, ja `a、b`), not a hard-coded comma
 * (i18n S2 sheets: a separator is text too).
 */
@Composable
fun joinedList(items: List<String>): String = items.reduceOrNull { a, b -> LarmuText.app_days_join(a = a, b = b).resolve() }.orEmpty()

/** The language's list separator alone (`app.days.join` with nothing around it: ko and en `, `, ja `、`), for spoken labels. */
@Composable
fun listSeparator(): String = LarmuText.app_days_join(a = "", b = "").resolve()
