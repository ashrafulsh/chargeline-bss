# Contributing

1. Branch from `dev`. Pull requests go to `dev`; nobody pushes to it directly.
2. Write the test first and see it fail.
3. Run `scripts/check.sh` before you push. CI runs the same groups.
4. Keep a pull request to one subject and small enough to read in one sitting.

## Rules the build checks

- The `domain` package of a service uses only the JDK, `platform-core` and, in charging, `rating-kernel`. It never uses an adapter, and never `double` or `float`.
- Java and SQL carry no comments. Put the intent into names, types and tests.
- Java is formatted by google-java-format: `./mvnw spotless:apply`.
- At least 80% of the lines of each module are covered by its tests.
- Every container has a memory limit, a read-only root, no capabilities, its own user, and publishes ports on `127.0.0.1` only.

A database change is a new Flyway file. A file that has been merged is never edited.
