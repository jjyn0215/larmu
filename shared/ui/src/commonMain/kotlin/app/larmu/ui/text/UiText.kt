package app.larmu.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A contract string with its arguments, resolved where the locale is known (composition or [load]). State holders keep
 * this instead of a finished String so a locale change re-resolves it. Build formatted ones with the generated
 * `LarmuText.<name>(placeholder = …)` (named arguments, P5 L4); an argument may itself be a [UiText].
 */
@Immutable
sealed interface UiText {
    data class Resource(val res: StringResource, val args: List<Any> = emptyList()) : UiText

    /** `{n}` is [quantity]: en picks the `.one` form for 1, ko always `other` (ui-contract/README 복수형). */
    data class Plural(val res: PluralStringResource, val quantity: Int, val args: List<Any>) : UiText

    /** Text the user typed (alarm, group and display names): shown as is, never used as a format string. */
    data class Raw(val text: String) : UiText

    companion object {
        fun of(res: StringResource): UiText = Resource(res)
    }
}

@Composable
fun UiText.resolve(): String = when (this) {
    is UiText.Resource -> stringResource(res, *args.map { it.resolveArg() }.toTypedArray())
    is UiText.Plural -> pluralStringResource(res, quantity, *args.map { it.resolveArg() }.toTypedArray())
    is UiText.Raw -> text
}

/** Outside composition (state holders, notifications), in the system resource environment. */
suspend fun UiText.load(): String = when (this) {
    is UiText.Resource -> getString(res, *args.map { it.loadArg() }.toTypedArray())
    is UiText.Plural -> getPluralString(res, quantity, *args.map { it.loadArg() }.toTypedArray())
    is UiText.Raw -> text
}

/**
 * In the composition's resource environment ([rememberResourceEnvironment]), e.g. a screen turning a state holder's
 * message into a snackbar from a coroutine: the same language and density as the screen, no system lookup.
 */
suspend fun UiText.load(environment: ResourceEnvironment): String = when (this) {
    is UiText.Resource -> getString(environment, res, *args.map { it.loadArg(environment) }.toTypedArray())
    is UiText.Plural -> getPluralString(environment, res, quantity, *args.map { it.loadArg(environment) }.toTypedArray())
    is UiText.Raw -> text
}

@Composable
private fun Any.resolveArg(): Any = if (this is UiText) resolve() else this

private suspend fun Any.loadArg(): Any = if (this is UiText) load() else this

private suspend fun Any.loadArg(environment: ResourceEnvironment): Any = if (this is UiText) load(environment) else this
