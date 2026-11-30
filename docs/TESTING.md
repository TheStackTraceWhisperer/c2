# Testing

## Caveman

* Test behaviors
* No test implementations
* Test prod code, not fake code written in test
* No prod API just for test
* No silent skip (`assumeTrue`, `@Disabled`, `disabledWithoutDocker`). Fail loud.
* No `Thread.sleep`
* No mock just to test mock
* Need retail DAT / Docker / cluster? Make `*IT`, add `@Tag("requires-*")`, run with `-Prequires-*`
