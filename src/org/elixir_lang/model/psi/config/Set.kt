package org.elixir_lang.model.psi.config

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.MacroRole
import org.elixir_lang.declaration.branchCandidates
import org.elixir_lang.expander.APPLICATION
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.model.psi.config.CallModule.Companion.ERLANG_APPLICATION
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirBitString
import org.elixir_lang.psi.ElixirCharToken
import org.elixir_lang.psi.ElixirDecimalFloat
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirMapOperation
import org.elixir_lang.psi.ElixirStructOperation
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.Quote
import org.elixir_lang.psi.WholeNumber
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.CallImpl.isPipe
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.completeKeywordEntries
import org.elixir_lang.psi.impl.keywordEntries
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Arrow

/** A first-level [key] of [app] that a `config/2,3` call sets to [value], the key written at [element]. */
class Set(val app: String, val key: WrittenKey, val element: PsiElement, val value: PsiElement) {
    companion object {
        /** The keys [call] sets where it is `Config`'s or `Mix.Config`'s `config/2,3` ([isConfigCall]). */
        @RequiresReadLock
        fun of(call: Call): List<Set> = candidates(call).takeIf { it.isNotEmpty() && isConfigCall(call) }.orEmpty()

        /**
         * The keys [call] sets where it is a `config/2,3` call, whatever module it calls: `config/2`'s keyword keys, or
         * `config/3`'s atom or alias key, of a literal app.
         */
        @RequiresReadLock
        fun candidates(call: Call): List<Set> {
            if (call.resolvedFinalArity() != 3) return options(call)?.sets.orEmpty()

            val arguments = arguments(call) ?: return emptyList()
            val app = app(arguments[0]) ?: return emptyList()
            val element = arguments[1]

            return when (val key = WrittenKey.of(element)) {
                is WrittenKey.Atom, WrittenKey.Alias -> listOf(Set(app, key, element, arguments[2]))
                WrittenKey.Module, WrittenKey.Unknown, WrittenKey.All -> emptyList()
            }
        }

        /**
         * Where [call] may set keys of an app that [of] can't name, whatever module it calls: a `config/2,3` call whose
         * key, options or app [candidates] can't read, at the argument it can't read; or a call of a name and arity that
         * writes the env as the file runs, at what names the app. Each is filed under its app, or
         * [ConfigIndexKey.AnyApp] where the app can't be read.
         */
        @RequiresReadLock
        fun unread(call: Call): List<Pair<ConfigIndexKey, PsiElement>> = listOfNotNull(unreadSetting(call)) + writes(call)

        /** Whether [unread] files a call of [name] and [arity] at the call itself, not at one of its arguments. */
        fun filedAtCall(name: String, arity: Int): Boolean = WRITES[Signature(name, arity)]?.writer == Writer.ONE

        /**
         * Whether [call], written as [module] says, reaches a module whose call of [module]'s name and arity [candidates],
         * [unread] or [imported] names.
         */
        @RequiresReadLock
        fun reaches(module: CallModule, call: Call): CallModule.Answer =
            module.reaches(call, modules(module.name, module.arity), macro = module.name == IMPORT_CONFIG_FUNCTION)

        /** The modules whose [name] and [arity] are the call [candidates], [unread] or [imported] names. */
        private fun modules(name: String, arity: Int): List<String> =
            if (isConfigName(name, arity)) CONFIG_MODULES else WRITES[Signature(name, arity)]?.let { listOf(it.module) }.orEmpty()

        /**
         * Where [file]'s value may be its config, as `Config.__eval__!` takes a list the file returns when no `config`
         * call ran: its last expression, filed under [ConfigIndexKey.AnyApp], when no `config` call at the file's top
         * level runs before it and it may be a list that no `config` call ran before ([mayBeConfig]).
         */
        @RequiresReadLock
        fun returned(file: PsiFile): PsiElement? =
            returnedCandidate(file)?.takeIf { candidate ->
                file.childExpressions().none(::runsConfig) && mayBeConfig(candidate)
            }

        /**
         * Whether [element] may be a list that no `config` call ran before: a list, or a value that may be one. A pipe
         * gives the value of the call it pipes into. A branching form or a parenthesis may be one where one of the values
         * it may give ([branchCandidates]) may be, and no `config` call in that clause runs before it; a value it can't
         * name, as a `with`'s unmatched value, may be one. Any other call may give any value.
         */
        @RequiresReadLock
        private fun mayBeConfig(element: PsiElement): Boolean {
            val value = element.stripAccessExpressionAndParentheses()
            if (value is ElixirList || value is QuotableKeywordList) return true
            givenBy(value)?.let { return mayBeConfig(it) }
            if (notAList(value)) return false
            val candidates = branchCandidates(value) ?: return true

            return candidates.any { statements ->
                statements == null ||
                    statements.dropLast(1).none(::runsConfig) && statements.lastOrNull()?.let(::mayBeConfig) == true
            }
        }

        /** Whether the statement [element] is a `config` call, or pipes into one. */
        @RequiresReadLock
        private fun runsConfig(element: PsiElement): Boolean =
            when (val value = element.stripAccessExpressionAndParentheses()) {
                is Call -> givenBy(value)?.let(::runsConfig) ?: isConfigCall(value)
                else -> false
            }

        /** The call whose value [value], a pipe, gives: the one on its right. */
        private fun givenBy(value: PsiElement): Call? =
            (value as? Arrow)?.takeIf { it.isPipe() }?.rightOperand()?.stripAccessExpressionAndParentheses() as? Call

        /** [file]'s last expression where, as written, it may be a list, which [returned] decides. */
        @RequiresReadLock
        fun returnedCandidate(file: PsiFile): PsiElement? =
            file.childExpressions(forward = false).firstOrNull()?.stripAccessExpressionAndParentheses()?.takeUnless(::notAListAsWritten)

        /**
         * The argument of [call] when it is an `import_config/1` call, whatever module it calls, which reads the file it
         * names.
         */
        @RequiresReadLock
        fun imported(call: Call): PsiElement? =
            call.takeIf { it.functionName() == IMPORT_CONFIG_FUNCTION && it.resolvedFinalArity() == 1 }
                ?.let { Read.arguments(it).singleOrNull() }

        private fun unreadSetting(call: Call): Pair<ConfigIndexKey, PsiElement>? {
            val arity = call.resolvedFinalArity()
            if (call.functionName() != CONFIG_FUNCTION || arity != 2 && arity != 3) return null
            val arguments = Read.arguments(call).takeIf { it.size == arity } ?: return null
            val app = app(arguments[0])?.let(ConfigIndexKey::App) ?: return ConfigIndexKey.AnyApp to arguments[0]
            val read = when (arity) {
                3 -> candidates(call).isNotEmpty()
                else -> options(call)?.complete == true
            }

            return if (read) null else app to arguments[1]
        }

        /**
         * Where [call], of a name and arity that writes the env, writes an app's env: the whole call, under the app its
         * first argument names, for a write of one app; each key, under its app, of a write of a list of apps and their
         * env ([completeKeywordEntries]), and the list where one of its entries isn't one.
         */
        private fun writes(call: Call): List<Pair<ConfigIndexKey, PsiElement>> {
            val arity = call.resolvedFinalArity()
            val writer = call.functionName()?.let { WRITES[Signature(it, arity)] }?.writer ?: return emptyList()
            val arguments = Read.arguments(call).takeIf { it.size == arity && arity > 0 } ?: return emptyList()
            val first = arguments[0]

            return when (writer) {
                Writer.ONE -> listOf((app(first)?.let(ConfigIndexKey::App) ?: ConfigIndexKey.AnyApp) to call)
                Writer.KEYWORDS ->
                    first.completeKeywordEntries()?.map { ConfigIndexKey.App(it.name) to it.key }
                        ?: listOf(ConfigIndexKey.AnyApp to first)
            }
        }

        /** Whether [call] is `Config`'s or `Mix.Config`'s `config/2,3` or `import_config/1`, or writes the env ([reaches]). */
        @RequiresReadLock
        private fun isConfigOrWrite(call: Call): Boolean {
            val module = CallModule.of(call)?.takeIf { modules(it.name, it.arity).isNotEmpty() } ?: return false

            return reaches(module, call) == CallModule.Answer.REACHES
        }

        /** What a call that writes the env writes. */
        private enum class Writer {
            /** One app's key. */
            ONE,

            /** The apps a keyword list's keys name, written as keywords or `{app, env}` tuples. */
            KEYWORDS,
        }

        private data class Signature(val name: String, val arity: Int)

        /** What a function of [module] that writes the env writes. */
        private class Writes(val writer: Writer, val module: String)

        private val WRITES: Map<Signature, Writes> =
            listOf(
                Triple(APPLICATION, Signature("put_env", 3), Writer.ONE),
                Triple(APPLICATION, Signature("put_env", 4), Writer.ONE),
                Triple(APPLICATION, Signature("delete_env", 2), Writer.ONE),
                Triple(APPLICATION, Signature("delete_env", 3), Writer.ONE),
                Triple(APPLICATION, Signature("put_all_env", 1), Writer.KEYWORDS),
                Triple(APPLICATION, Signature("put_all_env", 2), Writer.KEYWORDS),
                Triple(ERLANG_APPLICATION, Signature("set_env", 1), Writer.KEYWORDS),
                Triple(ERLANG_APPLICATION, Signature("set_env", 2), Writer.KEYWORDS),
                Triple(ERLANG_APPLICATION, Signature("set_env", 3), Writer.ONE),
                Triple(ERLANG_APPLICATION, Signature("set_env", 4), Writer.ONE),
                Triple(ERLANG_APPLICATION, Signature("unset_env", 2), Writer.ONE),
                Triple(ERLANG_APPLICATION, Signature("unset_env", 3), Writer.ONE),
                Triple(CallModule.MIX_CONFIG, Signature("persist", 1), Writer.KEYWORDS),
            ).associate { (module, signature, writer) -> signature to Writes(writer, module) }

        /**
         * What [element] names as an argument of a `config` call that may still be being written: its first argument
         * the app, its second a key of a literal app, or a keyword key of `config/2`'s options or a bare name in their
         * list. A key written after those options is no argument: the comma before it parses as an error after the
         * call, beside [element].
         */
        @RequiresReadLock
        fun slotAt(element: PsiElement): Slot? {
            val call = Keys.call(element)?.takeIf { it.resolvedFinalArity() in 1..3 && isConfigCallBeingWritten(it) }
                ?: return keyAfterOptions(element)
            val arguments = arguments(call) ?: return keyAfterOptions(element)

            return when (element) {
                arguments[0] -> Slot.App
                arguments.getOrNull(1) -> app(arguments[0])?.let { Slot.Key(it, options = call.resolvedFinalArity() == 2) }
                else -> options(call)?.let { (app, sets) ->
                    when {
                        sets.any { it.element == element } -> optionsKey(app, sets.filter { it.element != element })
                        element.parent == arguments[1] -> optionsKey(app, sets)
                        else -> null
                    }
                }
            }
        }

        private fun keyAfterOptions(element: PsiElement): Slot? {
            val comma = previous(element)?.takeIf { it is PsiErrorElement && it.firstChild?.node?.elementType == ElixirTypes.COMMA }
                ?: return null
            val (app, sets) = (previous(comma) as? Call)?.takeIf(::isConfigCall)?.let(::options) ?: return null

            return optionsKey(app, sets)
        }

        /** A keyword key of [app]'s options, which set [others] besides. */
        private fun optionsKey(app: String, others: List<Set>): Slot =
            Slot.Key(app, options = true, written = others.mapNotNull { (it.key as? WrittenKey.Atom)?.name })

        /**
         * The literal app of a `config/2` call with an options list, and the keys those options set: none for a list
         * that holds no keywords yet.
         */
        private fun options(call: Call): Options? {
            if (call.resolvedFinalArity() != 2) return null
            val arguments = arguments(call) ?: return null
            val app = app(arguments[0]) ?: return null
            val entries = arguments[1].keywordEntries() ?: return null
            val sets = entries.filterNotNull().map { Set(app, WrittenKey.Atom(it.name), it.key, it.value) }

            return Options(app, sets, complete = null !in entries)
        }

        /** A `config/2` call's literal [app], the keys its options set, and whether each of its options sets one. */
        private data class Options(val app: String, val sets: List<Set>, val complete: Boolean)

        private fun previous(element: PsiElement): PsiElement? =
            generateSequence(element.prevSibling) { it.prevSibling }
                .firstOrNull { it !is PsiWhiteSpace && it.node.elementType != ElixirTypes.EOL }

        /** [call]'s arguments, as [Read.arguments] gives them, when it is named `config`, whatever module it calls. */
        private fun arguments(call: Call): List<PsiElement>? {
            if (call.functionName() != CONFIG_FUNCTION) return null

            return Read.arguments(call).takeIf { it.size == call.resolvedFinalArity() }
        }

        private fun app(argument: PsiElement): String? = (argument as? ElixirAtom)?.let { AtomName.of(it) }

        /** Whether [call] is `Config`'s or `Mix.Config`'s `config/2,3`. */
        private fun isConfigCall(call: Call): Boolean = call.functionName() == CONFIG_FUNCTION && isConfigOrWrite(call)

        /** Whether [call], a `config` call that may still be being written, is `Config`'s or `Mix.Config`'s at an arity. */
        private fun isConfigCallBeingWritten(call: Call): Boolean =
            (maxOf(call.resolvedFinalArity(), 2)..3).any { arity ->
                reaches(CallModule(CallModule.qualifier(call), CONFIG_FUNCTION, arity), call) == CallModule.Answer.REACHES
            }

        /** Whether [call] is the macro [name]/0 of `Config` or `Mix.Config`. */
        @RequiresReadLock
        internal fun isConfigMacro(call: Call, name: String): Boolean =
            call.functionName() == name && call.resolvedFinalArity() == 0 &&
                CallModule.of(call)?.reaches(call, CONFIG_MODULES, macro = true) == CallModule.Answer.REACHES

        private fun isConfigName(name: String, arity: Int): Boolean =
            name == CONFIG_FUNCTION && (arity == 2 || arity == 3) || name == IMPORT_CONFIG_FUNCTION && arity == 1

        /**
         * Whether [element] is no list: as written ([notAListAsWritten]), or a call of `Config` or one that writes the
         * env, each of which returns `:ok`.
         */
        private fun notAList(element: PsiElement): Boolean =
            notAListAsWritten(element) || element is Call && isConfigOrWrite(element)

        /**
         * Whether [element], as written, is no list: a literal of another type, a module, or a call whose value is never
         * config ([MacroRole.Value.NEVER_CONFIG]).
         */
        private fun notAListAsWritten(element: PsiElement): Boolean =
            when (element) {
                is ElixirAtom, is WholeNumber, is ElixirDecimalFloat, is ElixirCharToken, is ElixirTuple, is ElixirBitString,
                is ElixirMapOperation, is ElixirStructOperation -> true
                is Quote -> !element.isCharList
                is Call -> MacroRole.value(element) == MacroRole.Value.NEVER_CONFIG
                else -> false
            }

        private val CONFIG_MODULES = listOf("Elixir.Config", CallModule.MIX_CONFIG)
        private const val CONFIG_FUNCTION = "config"
        private const val IMPORT_CONFIG_FUNCTION = "import_config"
    }
}
