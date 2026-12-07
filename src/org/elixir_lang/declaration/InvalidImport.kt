package org.elixir_lang.declaration

import org.elixir_lang.NameArity

/**
 * An `import`'s `only:` key, [nameArity], that names nothing [module] lets the import import.
 *
 * @property module the module the import names, as the expansion reads it, as atom text
 */
data class InvalidImport(val module: String, val nameArity: NameArity)
