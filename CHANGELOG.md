# Changelog

## 26.39

### Added

- Tests, run with `saule test`. A ▶ in the gutter beside each `test` and `describe` runs that test or group alone, with an icon for how it went last time. Right-click ▸ Run runs the test the caret is in, a file's tests, or a folder's.
- A Saule Test run configuration: a file or folder, a test or group by its full name, and *Update snapshots*. Results show as a tree of files, groups and tests, each failure with what `saule test` says of it, and double-click jumps to the test.
- The language server's ▶ Run test and Run all tests in file lenses run the same configuration.
- Highlighting for calls written with a trailing block and no parentheses, as tests are: `test "adds" do`, `describe "Cart" do`, `before do`, `after do`.

## 26.37

### Added

- Highlighting for multi-line strings, which Saule 26.37 adds: `[[ … ]]`, and `[==[ … ]==]` that ends only at its own bracket. Block comments take the same levels, `--[==[ … ]==]`.
- Highlighting for string interpolation, which Saule 26.37 adds: `"${name} has ${hp} HP"`. The code inside `${…}` is coloured as code, strings and tables in it included, and a format such as `${price:.2f}` is marked. Both have their own entry under Settings ▸ Editor ▸ Color Scheme ▸ Saule. `\${` stays text, and `[[ … ]]` strings never interpolate.

## 26.36

### Added

- Highlighting for `const`, which Saule 26.36 adds: `const LIMIT: integer = 8`, `export const NAME = "x"`, and `const` and `static const` fields.
- Tests that the lexer and the indentation never fail on a file being edited. They run on every prefix of the shared programs, which is every state a file passes through while being typed out, and on the programs with any one character deleted. They also check that the lexer restarted at any token reads the same tokens to the end.

## 26.35

### Fixed

- A keyword written after a dot is highlighted as the member it is: `String.match(s, p)` and `range.end` were coloured as a `match` and an `end`, and indented the lines after them as if a block had opened or closed.
- A float with an exponent (`1e9`, `1.5e-3`, `6E+23`) is one number. It was a number, a name and a number.
- `a < b and c > (d)` is highlighted as two comparisons, not as a call with type arguments.
- Enter after two brackets opened on one line, `HStack(children: {`, steps in one level, where `saule fmt` puts the line. It stepped in one level for each bracket.
- Enter between `[` and `]` puts the closing bracket on a line of its own, as it does between `(` `)` and `{` `}`.
- A condition or a loop header broken across lines inside a call's brackets is indented as `saule fmt` lays it out, and so is the body after its `then` or `do`.
- A `fn` type in a parameter list (`open: fn(string, fn(string) -> nil)`), in a table's type, or as an arrow function's parameter no longer indents the next line as if it opened a block.
- A trailing block that takes parameters, `Dropdown(items) do (index: integer)`, indents its body one level.
- The program a new project starts with is laid out as `saule fmt` prints it, so the first save does not rewrite it.

### Added

- Tests that the lexer agrees with the Saule lexer on every kind of token, that the indentation agrees with `saule fmt` on a shared program, and tests that run in a headless IDE: typing, Enter, comments, brackets, run configurations and the new-project files. See "Tests" in the README.

## 26.32

### Added

- Highlighting for `type` and `is`, which Saule 26.32 reserves: `type Name = T` declares an alias, and `v is T` tests a type.
- A `fn` type in an alias (`type Handler = fn() -> nil`) or after `is` no longer indents the next line as if it opened a block.

## 26.20

### Security

- A project's own `target/debug/saule-lsp` is no longer run just because the project was opened. The installed toolchain is used instead, and running a project's build is now an opt-in setting.
- Relative `PATH` entries are no longer searched.

### Added

- `~/.saule/bin` is searched after `PATH`, so an editor started from a launcher finds the toolchain without any setup.
- Highlighting and indentation for `finally`, and highlighting for `byte` and `bytes`.

### Changed

- Builds with Java 21, which the 2024.2 platform requires.
- Removed `userdata` and `thread`, which are not Saule types.

## Releasing

Release the Saule toolchain first, then push a `v<version>` tag here. The tag runs CI, which publishes to JetBrains Marketplace using the `JETBRAINS_TOKEN` repository secret. The first upload has to be made by hand on the Marketplace site.
