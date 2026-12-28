# Getting Started

<a id="sec-requirements"></a>

## Requirements

- JDK 21 or newer
- Maven 3.9 or newer
- a graphical desktop environment for the Swing user interface

<a id="sec-build"></a>

## Build

Run the full build from the repository root:

```sh
mvn -q verify
```

The build checks all modules and runs the tests. The runnable fat JAR is
created in the `sysomat-dist` module.

<a id="sec-start"></a>

## Start

```sh
java -jar sysomat-dist/target/sysomat.jar
```

A new window opens with the sample program. The sample computes `10 + 20 - 5`,
stores the result in `total`, and then jumps back to the beginning repeatedly.
It produces no console output; the register, memory, and event views show the
execution step by step.

<a id="sec-examples"></a>

## Example verification

Canonical examples and their expected end states are documented in
[`examples/README.md`](../../examples/README.md). Check all examples with:

```sh
mvn -q -pl sysomat-ui -am \
  -Dtest=ExamplesTest,SyscExamplesTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

<a id="sec-next"></a>

## Next

After starting, the [user interface](user-interface-en.md) page describes menus,
execution, and sessions. The German version starts at
[getting-started.md](getting-started.md).
