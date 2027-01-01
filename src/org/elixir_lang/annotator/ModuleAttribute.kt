package org.elixir_lang.annotator

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiRecursiveElementVisitor
import com.intellij.psi.tree.TokenSet
import org.elixir_lang.ElixirSyntaxHighlighter
import org.elixir_lang.eex.Language
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.model.psi.type.TypeVariableSymbol
import org.elixir_lang.model.psi.type.TypeVariables
import org.elixir_lang.model.psi.type.isNamedTypeLabel
import org.elixir_lang.psi.*
import org.elixir_lang.psi.ModuleAttribute.isCallbackName
import org.elixir_lang.psi.ModuleAttribute.isDocumentationName
import org.elixir_lang.psi.ModuleAttribute.isSpecificationName
import org.elixir_lang.psi.ModuleAttribute.isTypeName
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Function.UNQUOTE_SPLICING
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.identifierName
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.operation.*
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification

/**
 * Annotates module attributes.
 */
internal class ModuleAttribute : Annotator, DumbAware {
    /*
     * Public Instance Methods
     */
    /**
     * Annotates the specified PSI element.
     * It is guaranteed to be executed in non-reentrant fashion.
     * I.e there will be no call of this method for this instance before previous call get completed.
     * Multiple instances of the annotator might exist simultaneously, though.
     *
     * @param element to annotate.
     * @param holder  the container which receives annotations created by the plugin.
     */
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        // if there exists an EEx tag as a parent, we're in an EEx file
        if (!element.containingFile.viewProvider.languages.contains(Language.INSTANCE)) {
            element.accept(
                object : PsiRecursiveElementVisitor() {
                    /*
                     *
                     * Instance Methods
                     *
                     */
                    /*
                     * Public Instance Methods
                     */
                    override fun visitElement(element: PsiElement) {
                        if (element is AtOperation) {
                            visitMaybeUsage(element)
                        } else if (element is AtUnqualifiedNoParenthesesCall<*>) {
                            visitDeclaration(element)
                        }
                    }

                    /*
                     * Private Instance Methods
                     */
                    private fun visitDeclaration(atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>) {
                        val atIdentifier = atUnqualifiedNoParenthesesCall.atIdentifier
                        val textRange = atIdentifier.textRange
                        val identifier = atIdentifier.identifierName()

                        when {
                            isCallbackName(identifier) -> {
                                Highlighter.highlight(holder, textRange, ElixirSyntaxHighlighter.MODULE_ATTRIBUTE)
                                highlightCallback(atUnqualifiedNoParenthesesCall, holder)
                            }

                            isDocumentationName(identifier) -> {
                                Highlighter.highlight(
                                    holder,
                                    textRange,
                                    ElixirSyntaxHighlighter.DOCUMENTATION_MODULE_ATTRIBUTE
                                )
                                highlightDocumentationText(atUnqualifiedNoParenthesesCall, holder)
                            }

                            isTypeName(identifier) -> {
                                Highlighter.highlight(holder, textRange, ElixirSyntaxHighlighter.MODULE_ATTRIBUTE)
                                highlightType(atUnqualifiedNoParenthesesCall, holder)
                            }

                            isSpecificationName(identifier) -> {
                                Highlighter.highlight(holder, textRange, ElixirSyntaxHighlighter.MODULE_ATTRIBUTE)
                                highlightSpecification(atUnqualifiedNoParenthesesCall, holder)
                            }

                            else -> {
                                Highlighter.highlight(holder, textRange, ElixirSyntaxHighlighter.MODULE_ATTRIBUTE)
                            }
                        }
                    }

                    private fun visitMaybeUsage(element: AtOperation) {
                        element.operand()?.let { operand ->
                            if (operand !is ElixirAccessExpression) {
                                visitUsage(element)
                            }
                        }
                    }

                    private fun visitUsage(atNonNumericOperation: AtOperation) {
                        Highlighter.highlight(
                            holder,
                            atNonNumericOperation.textRange,
                            ElixirSyntaxHighlighter.MODULE_ATTRIBUTE
                        )
                    }
                }
            )
        }
    }

    /*
     * Private Instance Methods
     */
    private fun error(userMessage: String, element: PsiElement) {
        Logger.error(this.javaClass, userMessage, element)
    }

    private fun highlightCallback(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightSpecification(
            atUnqualifiedNoParenthesesCall,
            annotationHolder,
            ElixirSyntaxHighlighter.CALLBACK
        )
    }

    private fun highlightDocumentationText(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        holder: AnnotationHolder,
    ) {
        atUnqualifiedNoParenthesesCall.argument?.let { argument ->
            when (argument) {
                is ElixirAtomKeyword, is ElixirAtom -> {
                    if (AtomName.of(argument) == "false") {
                        holder
                            .newAnnotation(
                                HighlightSeverity.WEAK_WARNING,
                                "Will make documented invisible to the documentation extraction tools like ExDoc."
                            )
                            .range(argument)
                            .create()
                    }
                }

                is Quote ->
                    Textual.highlightQuote(holder, argument, ElixirSyntaxHighlighter.DOCUMENTATION_TEXT)

                is Sigil ->
                    Textual.highlightSigil(holder, argument, ElixirSyntaxHighlighter.DOCUMENTATION_TEXT)
            }
        }
    }

    /**
     * Highlights the function call name as a `ElixirSyntaxHighlighter.SPECIFICATION
     */
    private fun highlightSpecification(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightSpecification(
            atUnqualifiedNoParenthesesCall,
            annotationHolder,
            ElixirSyntaxHighlighter.SPECIFICATION
        )
    }

    /**
     * Highlights the function name of the declared @type, @typep, or @opaque as an [ElixirSyntaxHighlighter.TYPE]
     * and the its parameters as [ElixirSyntaxHighlighter.TYPE_PARAMETER].
     */
    private fun highlightType(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        annotationHolder: AnnotationHolder,
    ) {
        val typeParameterNameSet = TypeVariables.declaredBy(atUnqualifiedNoParenthesesCall).map(::typeParameterName).toSet()

        CallDefinitionSpecification.head(atUnqualifiedNoParenthesesCall)?.let { head ->
            highlightTypeName(head, annotationHolder)

            // One without parentheses or a `::` is coloured below.
            if (head !is UnqualifiedNoParenthesesCall<*> || head !== atUnqualifiedNoParenthesesCall.argument) {
                highlightTypesAndTypeParameterUsages(
                    CallDefinitionHead.writtenParameters(head).orEmpty(),
                    typeParameterNameSet,
                    annotationHolder
                )
            }
        }

        // A `=` is invalid.  It will be marked by MatchOperatorInsteadOfTypeOperator inspection as an error
        val definition = CallDefinitionSpecification.definition(atUnqualifiedNoParenthesesCall)
            ?: CallDefinitionSpecification.matchForTypeOperator(atUnqualifiedNoParenthesesCall)?.rightOperand()

        definition?.let { highlightTypesAndTypeParameterUsages(it, typeParameterNameSet, annotationHolder) }

        // What is written where there is no head, and the arguments of one without parentheses
        when (val argument = atUnqualifiedNoParenthesesCall.argument) {
            // `nil :: definition`
            is Match, is Type ->
                (argument.leftOperand()?.stripAccessExpression() as? ElixirAtomKeyword)
                    ?.let { highlightTypeName(it, annotationHolder) }

            is QuotableKeywordList -> {
                argument.quotableKeywordPairList().singleOrNull()?.let { quotableKeywordPair ->
                    // occurs when user does `my_type: definition` instead of `my_type :: definition`
                    val quotableKeywordKey = quotableKeywordPair.keywordKey

                    if (quotableKeywordKey is ElixirKeywordKey) {
                        Highlighter.highlight(
                            annotationHolder,
                            quotableKeywordKey.textRange,
                            ElixirSyntaxHighlighter.TYPE
                        )
                    }

                    val quotableKeywordValue = quotableKeywordPair.keywordValue
                    highlightTypesAndTypeParameterUsages(
                        quotableKeywordValue, emptySet<String>(),
                        annotationHolder
                    )
                }
                // Otherwise, allow the normal, non-type highlighting
            }

            /* Pretend that `::` separates the functionNameElement from the arguments, so that
               ```
               @type coefficient non_neg_integer | :qNaN | :sNaN | :inf
               ```
               is retreated like
               ```
               @type coefficient :: non_neg_integer | :qNaN | :sNaN | :inf
               ```
             */
            is UnqualifiedNoParenthesesCall<*> ->
                if (Unquote.unquotedArgument(argument) == null) {
                    highlightTypesAndTypeParameterUsages(
                        argument.noParenthesesOneArgument, emptySet<String>(),
                        annotationHolder
                    )
                }

            // Anything else is not a type the annotator colours
            else -> Unit
        }
    }

    private fun highlightTypeError(
        element: PsiElement,
        message: String,
        annotationHolder: AnnotationHolder,
    ) {
        annotationHolder.newAnnotation(HighlightSeverity.ERROR, message).range(element).create()
    }

    private fun highlightTypeName(call: Call, annotationHolder: AnnotationHolder) {
        call.functionNameElement()?.let {
            highlightTypeName(it, annotationHolder)
        }
    }

    private fun highlightTypeName(typeName: PsiElement, annotationHolder: AnnotationHolder) {
        Highlighter.highlight(
            annotationHolder,
            typeName.textRange,
            ElixirSyntaxHighlighter.TYPE
        )
    }

    /**
     * Recursively highlights the types under `atUnqualifiedNoParenthesesCall`.
     *
     * @param leftMostFunctionNameTextAttributesKey      the [ElixirSyntaxHighlighter] [TextAttributesKey] for the
     * name of the callback, type, or function being declared
     */
    private fun highlightSpecification(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        annotationHolder: AnnotationHolder,
        leftMostFunctionNameTextAttributesKey: TextAttributesKey,
    ) {
        atUnqualifiedNoParenthesesCall.argument?.let { argument ->
            val restrictions = (argument as? When)?.rightOperand()
            val typeParameterNameSet = restrictions?.let(::specificationTypeParameterNameSet) ?: emptySet()

            CallDefinitionSpecification.head(atUnqualifiedNoParenthesesCall)?.let { head ->
                highlightSpecification(
                    head,
                    annotationHolder,
                    leftMostFunctionNameTextAttributesKey,
                    typeParameterNameSet
                )
            }

            CallDefinitionSpecification.definition(atUnqualifiedNoParenthesesCall)?.let { returnType ->
                highlightTypesAndTypeParameterUsages(
                    returnType,
                    typeParameterNameSet,
                    annotationHolder
                )
            }

            restrictions?.let {
                highlightTypesAndSpecificationTypeParameterDeclarations(
                    it,
                    typeParameterNameSet,
                    annotationHolder
                )
            }
        }
    }

    private fun highlightSpecification(
        call: Call,
        annotationHolder: AnnotationHolder,
        leftMostFunctionNameTextAttributesKey: TextAttributesKey,
        typeParameterNameSet: Set<String?>,
    ) {
        call.functionNameElement()?.let {
            Highlighter.highlight(
                annotationHolder,
                it.textRange,
                leftMostFunctionNameTextAttributesKey
            )
        }

        highlightTypesAndTypeParameterUsages(
            CallDefinitionHead.writtenParameters(call).orEmpty(),
            typeParameterNameSet,
            annotationHolder
        )
    }

    private fun highlightTypesAndSpecificationTypeParameterDeclarations(
        quotableKeywordPair: QuotableKeywordPair,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        val keywordKey: PsiElement = quotableKeywordPair.keywordKey

        if (typeParameterNameSet.contains(typeParameterName(keywordKey))) {
            Highlighter.highlight(annotationHolder, keywordKey.textRange, ElixirSyntaxHighlighter.TYPE_PARAMETER)
        } else {
            highlightTypesAndTypeParameterUsages(
                keywordKey,
                typeParameterNameSet,
                annotationHolder
            )
        }

        highlightTypesAndTypeParameterUsages(
            quotableKeywordPair.keywordValue,
            typeParameterNameSet,
            annotationHolder
        )
    }

    /**
     * `::` is an error, but can happen due to user error either because they think `::` should work in the `when`
     * clause or when overtyping the `:` for the proper keyword list used in `when`.
     */
    private fun highlightTypesAndSpecificationTypeParameterDeclarations(
        type: Type,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        type.leftOperand()?.let {
            if (typeParameterNameSet.contains(typeParameterName(it))) {
                Highlighter.highlight(annotationHolder, it.textRange, ElixirSyntaxHighlighter.TYPE_PARAMETER)
            } else {
                highlightTypesAndTypeParameterUsages(
                    it,
                    typeParameterNameSet,
                    annotationHolder
                )
            }
        }

        type.rightOperand()?.let {
            highlightTypesAndTypeParameterUsages(
                it,
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    private fun highlightTypesAndSpecificationTypeParameterDeclarations(
        psiElement: PsiElement,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        when (psiElement) {
            is ElixirAccessExpression, is ElixirKeywords, is ElixirList, is ElixirNoParenthesesKeywords -> {
                highlightTypesAndSpecificationTypeParameterDeclarations(
                    psiElement.children,
                    typeParameterNameSet,
                    annotationHolder
                )
            }

            is QuotableKeywordPair -> {
                highlightTypesAndSpecificationTypeParameterDeclarations(
                    psiElement,
                    typeParameterNameSet,
                    annotationHolder
                )
            }

            is Type -> {
                highlightTypesAndSpecificationTypeParameterDeclarations(
                    psiElement,
                    typeParameterNameSet,
                    annotationHolder
                )
            }

            is UnqualifiedNoArgumentsCall<*> -> {
                highlightTypesAndSpecificationTypeParameterDeclarations(
                    psiElement,
                    typeParameterNameSet,
                    annotationHolder
                )
            }

            // Anything else declares no specification type parameter
            else -> Unit
        }
    }

    private fun highlightTypesAndSpecificationTypeParameterDeclarations(
        psiElements: Array<PsiElement>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        for (psiElement in psiElements) {
            highlightTypesAndSpecificationTypeParameterDeclarations(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    private fun highlightTypesAndSpecificationTypeParameterDeclarations(
        unqualifiedNoArgumentsCall: UnqualifiedNoArgumentsCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        if (typeParameterNameSet.contains(unqualifiedNoArgumentsCall.functionName())) {
            val functionNameElement = unqualifiedNoArgumentsCall.functionNameElement()
            Highlighter.highlight(
                annotationHolder,
                functionNameElement.textRange,
                ElixirSyntaxHighlighter.TYPE_PARAMETER
            )
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        arguments: Arguments,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            arguments.arguments(),
            typeParameterNameSet,
            annotationHolder
        )
    }

    private fun highlightTypesAndTypeParameterUsages(
        decimalFloat: ElixirDecimalFloat,
        annotationHolder: AnnotationHolder,
    ) {
        val parent = decimalFloat.parent
        var message: String? = null

        if (parent is ElixirAccessExpression) {
            val grandParent = parent.parent
            if (grandParent is Two) {
                grandParent.operator()?.let { operator ->
                    val rangeOperators = operator.node.getChildren(TokenSet.create(ElixirTypes.RANGE_OPERATOR))

                    if (rangeOperators.isNotEmpty()) {
                        message = "Floats aren't allowed in Ranges"
                    }
                }
            }
        }

        if (message == null) {
            message = "Float literals are not allowed in types: use float() instead"
        }

        highlightTypeError(decimalFloat, message, annotationHolder)
    }

    private fun highlightTypesAndTypeParameterUsages(
        mapOperation: ElixirMapOperation,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            mapOperation.mapArguments,
            typeParameterNameSet,
            annotationHolder
        )
    }

    private fun highlightTypesAndTypeParameterUsages(
        mapUpdateArguments: ElixirMapUpdateArguments,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        for (child in mapUpdateArguments.children) {
            if (child !is Operator) {
                highlightTypesAndTypeParameterUsages(
                    child,
                    typeParameterNameSet,
                    annotationHolder
                )
            }
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        stabOperation: ElixirStabOperation,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        val stabParenthesesSignature = stabOperation.stabParenthesesSignature

        if (stabParenthesesSignature != null) {
            highlightTypesAndTypeParameterUsages(
                stabParenthesesSignature,
                typeParameterNameSet,
                annotationHolder
            )
        } else {
            stabOperation.stabNoParenthesesSignature?.let {
                highlightTypesAndTypeParameterUsages(
                    it,
                    typeParameterNameSet,
                    annotationHolder
                )
            }
        }

        stabOperation.stabBody?.let {
            highlightTypesAndTypeParameterUsages(
                it,
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        stabParenthesesSignature: ElixirStabParenthesesSignature,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        val children = stabParenthesesSignature.children

        if (children.size == 1) {
            highlightTypesAndTypeParameterUsages(
                children[0],
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        structOperation: ElixirStructOperation,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        structOperation.mapArguments?.let {
            highlightTypesAndTypeParameterUsages(it, typeParameterNameSet, annotationHolder)
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        infix: Infix,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        infix.leftOperand()?.let {
            highlightTypesAndTypeParameterUsages(
                it,
                typeParameterNameSet,
                annotationHolder
            )
        }
        infix.rightOperand()?.let {
            highlightTypesAndTypeParameterUsages(
                it,
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        psiElement: PsiElement,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        when (psiElement) {
            is Arguments -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirAccessExpression,
            is ElixirAssociationsBase,
            is ElixirAssociations,
            is ElixirContainerAssociationOperation,
            is ElixirKeywordPair,
            is ElixirKeywords,
            is ElixirList,
            is ElixirMapArguments,
            is ElixirMapConstructionArguments,
            is ElixirNoParenthesesArguments,
            is ElixirParentheticalStab,
            is ElixirStab,
            is ElixirStabBody,
            is ElixirStabNoParenthesesSignature,
            is ElixirTuple,
            -> highlightTypesAndTypeParameterUsages(
                psiElement.children,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirDecimalFloat -> highlightTypesAndTypeParameterUsages(
                psiElement,
                annotationHolder
            )

            is ElixirMapOperation -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirMapUpdateArguments -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirRelativeIdentifier ->
                Highlighter.highlight(annotationHolder, psiElement.textRange, ElixirSyntaxHighlighter.TYPE)

            is UnqualifiedNoArgumentsCall<*> -> {
                // highlight entire element
                val name = typeParameterName(psiElement)
                val textAttributesKey: TextAttributesKey = if (name in typeParameterNameSet && !isNamedTypeLabel(psiElement)) {
                    ElixirSyntaxHighlighter.TYPE_PARAMETER
                } else {
                    ElixirSyntaxHighlighter.TYPE
                }
                Highlighter.highlight(annotationHolder, psiElement.textRange, textAttributesKey)
            }

            is ElixirStabParenthesesSignature -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirStabOperation -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirStructOperation -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is ElixirLine,
            is ElixirHeredoc,
            ->
                highlightTypeError(psiElement, "Char Lists and Strings aren't allowed in types", annotationHolder)

            is AtOperation,
                /* Occurs in the case of typing a {@code @type name ::} above a {@code @doc <HEREDOC>} and the
                                   {@code @doc <HEREDOC>} is interpreted as the right-operand of {@code ::} */
            is AtUnqualifiedNoParenthesesCall<*>,  // leave normal highlighting
            is BracketOperation,
            is ElixirAlias,
            is ElixirAtom,
            is ElixirAtomKeyword,
            is ElixirBitString,
            is ElixirCharToken,
            // Every base highlights as an ordinary number, so match the supertype rather than
            // enumerating them; enumerating left hexadecimal and octal uncoloured.
            is WholeNumber,
                // Fixes #2583
            is ElixirEmptyParentheses,
            is ElixirKeywordKey,  /* happens when :: is typed in `@spec` above function clause that uses `do:` */
            is ElixirNoParenthesesKeywords,
            is ElixirMatchedUnaryOperation,
            is ElixirVariable,
            is ElixirUnmatchedUnaryOperation,
            is When,
            -> Unit

            is Infix -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is QualifiedParenthesesCall<*> -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is QualifiedAlias -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is QualifiedNoArgumentsCall<*> -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is QualifiedNoParenthesesCall<*> -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            is UnqualifiedNoParenthesesCall<*> ->
                // What `unquote x` or `unquote_splicing x` unquotes is code, not a type.
                if (Unquote.unquotedArgument(psiElement) == null) {
                    highlightTypesAndTypeParameterUsages(
                        psiElement,
                        typeParameterNameSet,
                        annotationHolder
                    )
                }

            is UnqualifiedParenthesesCall<*> -> {
                // `unquote_splicing` is being used to splat arguments or fields of a struct into the type.
                // The arguments to `unquote_splicing` are normal calls or variables, not types.
                if (!psiElement.isCalling(KERNEL, UNQUOTE_SPLICING, 1)) {
                    highlightTypesAndTypeParameterUsages(
                        psiElement,
                        typeParameterNameSet,
                        annotationHolder
                    )
                }
            }
            // while typing body with parentheses before relative name like in `@type name :: String.()`
            is DotCall<*> -> highlightTypesAndTypeParameterUsages(
                psiElement,
                typeParameterNameSet,
                annotationHolder
            )

            // Anything else is not a type the annotator colours
            else -> Unit
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        psiElements: Array<PsiElement>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        for (psiElement in psiElements) {
            highlightTypesAndTypeParameterUsages(psiElement, typeParameterNameSet, annotationHolder)
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        psiElements: List<PsiElement>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        for (psiElement in psiElements) {
            highlightTypesAndTypeParameterUsages(psiElement, typeParameterNameSet, annotationHolder)
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        qualifiedAlias: QualifiedAlias,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            qualifiedAlias.firstChild,
            typeParameterNameSet,
            annotationHolder
        )
        highlightTypesAndTypeParameterUsages(
            qualifiedAlias.lastChild,
            typeParameterNameSet,
            annotationHolder
        )
    }

    private fun highlightTypesAndTypeParameterUsages(
        qualifiedNoArgumentsCall: QualifiedNoArgumentsCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            qualifiedNoArgumentsCall.firstChild,
            typeParameterNameSet,
            annotationHolder
        )
        highlightTypesAndTypeParameterUsages(
            qualifiedNoArgumentsCall.relativeIdentifier,
            typeParameterNameSet,
            annotationHolder
        )
    }

    private fun highlightTypesAndTypeParameterUsages(
        qualifiedNoParenthesesCall: QualifiedNoParenthesesCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            qualifiedNoParenthesesCall.firstChild,
            typeParameterNameSet,
            annotationHolder
        )
        highlightTypesAndTypeParameterUsages(
            qualifiedNoParenthesesCall.relativeIdentifier,
            typeParameterNameSet,
            annotationHolder
        )
        highlightTypesAndTypeParameterUsages(
            qualifiedNoParenthesesCall.primaryArguments(),
            typeParameterNameSet,
            annotationHolder
        )
    }

    private fun highlightTypesAndTypeParameterUsages(
        qualifiedParenthesesCall: QualifiedParenthesesCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            qualifiedParenthesesCall.firstChild,
            typeParameterNameSet,
            annotationHolder
        )
        highlightTypesAndTypeParameterUsages(
            qualifiedParenthesesCall.relativeIdentifier,
            typeParameterNameSet,
            annotationHolder
        )
        highlightTypesAndTypeParameterUsages(
            qualifiedParenthesesCall.primaryArguments(),
            typeParameterNameSet,
            annotationHolder
        )
        qualifiedParenthesesCall.secondaryArguments()?.let {
            highlightTypesAndTypeParameterUsages(
                it.map { element -> element!! },
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        unqualifiedNoParenthesesCall: UnqualifiedNoParenthesesCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        val functionNameElement = unqualifiedNoParenthesesCall.functionNameElement()

        if (functionNameElement != null) {
            Highlighter.highlight(annotationHolder, functionNameElement.textRange, ElixirSyntaxHighlighter.TYPE)
            for (psiElement in unqualifiedNoParenthesesCall.primaryArguments()) {
                if (psiElement != null) {
                    highlightTypesAndTypeParameterUsages(
                        psiElement,
                        typeParameterNameSet,
                        annotationHolder
                    )
                }
            }
        } else {
            error("Cannot highlight types and type parameter usages", unqualifiedNoParenthesesCall)
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        unqualifiedParenthesesCall: UnqualifiedParenthesesCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        if (!unqualifiedParenthesesCall.isCalling(KERNEL, Function.UNQUOTE, 1)) {
            val functionNameElement = unqualifiedParenthesesCall.functionNameElement()

            if (functionNameElement != null) {
                Highlighter.highlight(annotationHolder, functionNameElement.textRange, ElixirSyntaxHighlighter.TYPE)

                for (psiElement in unqualifiedParenthesesCall.primaryArguments()) {
                    if (psiElement != null) {
                        highlightTypesAndTypeParameterUsages(
                            psiElement,
                            typeParameterNameSet,
                            annotationHolder
                        )
                    }
                }

                unqualifiedParenthesesCall
                    .secondaryArguments()
                    ?.map { it!! }
                    ?.let {
                        highlightTypesAndTypeParameterUsages(
                            it,
                            typeParameterNameSet,
                            annotationHolder
                        )
                    }
                    ?: return
            } else {
                error("Cannot highlight types and type parameter usages", unqualifiedParenthesesCall)
            }
        }
    }

    private fun highlightTypesAndTypeParameterUsages(
        dotCall: DotCall<*>,
        typeParameterNameSet: Set<String?>,
        annotationHolder: AnnotationHolder,
    ) {
        highlightTypesAndTypeParameterUsages(
            dotCall.firstChild,
            typeParameterNameSet,
            annotationHolder
        )

        for (parenthesesArguments in dotCall.parenthesesArgumentsList) {
            highlightTypesAndTypeParameterUsages(
                parenthesesArguments.arguments(),
                typeParameterNameSet,
                annotationHolder
            )
        }
    }

    /** The atom [element] names, so a parameter written `µ` and one written `μ` are one. */
    private fun typeParameterName(element: PsiElement): String =
        TypeVariableSymbol.variableName(element) ?: element.text

    private fun specificationTypeParameterNameSet(keywordPair: ElixirKeywordPair): Set<String?> =
        setOf(typeParameterName(keywordPair.keywordKey))

    private fun specificationTypeParameterNameSet(noParenthesesKeywordPair: ElixirNoParenthesesKeywordPair): Set<String?> =
        setOf(typeParameterName(noParenthesesKeywordPair.keywordKey))

    /**
     * A type operator is an error, keyword pairs should be used for `when type: definition` for expression-local types,
     * but using `::` is a common error, so support it.
     */
    private fun specificationTypeParameterNameSet(type: Type): Set<String?> =
        type.leftOperand()?.let {
            setOf(typeParameterName(it))
        } ?: let {
            error("Type does not have a left operand", type)
            emptySet<String>()
        }

    private fun specificationTypeParameterNameSet(psiElement: PsiElement): Set<String?> =
        when (psiElement) {
            is ElixirAccessExpression, is ElixirKeywords, is ElixirList, is ElixirNoParenthesesKeywords -> {
                specificationTypeParameterNameSet(psiElement.children)
            }

            is ElixirKeywordPair -> {
                specificationTypeParameterNameSet(psiElement)
            }

            is Type -> {
                specificationTypeParameterNameSet(psiElement)
            }

            is ElixirNoParenthesesKeywordPair -> {
                specificationTypeParameterNameSet(psiElement)
            }

            is UnqualifiedNoArgumentsCall<*> -> {
                specificationTypeParameterNameSet(psiElement)
            }

            is UnqualifiedNoParenthesesCall<*> -> {
                specificationTypeParameterNameSet(psiElement)
            }

            // Anything else names no specification type parameter
            else -> emptySet()
        }

    private fun specificationTypeParameterNameSet(psiElements: Array<PsiElement>): Set<String?> =
        psiElements.flatMapTo(mutableSetOf()) {
            specificationTypeParameterNameSet(it)
        }

    /**
     * Occurs temporarily while typing before `:` in KeywordPairs after the `when`, such as in
     * `@spec foo(id) :: id when id` before finishing typing `@spec foo(id) :: id when id: String.t`.
     */
    private fun specificationTypeParameterNameSet(unqualifiedNoArgumentsCall: UnqualifiedNoArgumentsCall<*>): Set<String?> =
        unqualifiedNoArgumentsCall.functionName()?.let {
            setOf(it)
        } ?: emptySet<String>()

    // A definition clause head names its type parameters through `when`, not here
    private fun specificationTypeParameterNameSet(
        @Suppress("UNUSED_PARAMETER") unqualifiedNoParenthesesCall: UnqualifiedNoParenthesesCall<*>,
    ): Set<String?> = emptySet()
}
