# ADR-0001: Spring Boot 4, Maven and embedded H2 for the v1 Java app

**Date**: 2026-12-16
**Status**: accepted
**Deciders**: lao-git (Java requirement), lead agent (v1 implementation defaults)

## Context

keep-me-informed is a greenfield project. The reader requires Java. Version 1 must be a
single-user, local app that polls news feeds on a schedule, stores articles and reviews,
calls an optional LLM, serves a JSON API and a browser dashboard, and is easy to run
from a fresh checkout without external infrastructure. The repository had no build or
application code before this work.

## Decision

Use **Java 21**, **Spring Boot 4.1.3** with Spring MVC, Spring Data JPA, Flyway and an
embedded **H2 file database**, built with the **Maven wrapper**. The browser dashboard is
plain static HTML/CSS/JS served by the same application, with no frontend build step.
The default bind address is `127.0.0.1`.

## Alternatives Considered

### Alternative 1: Quarkus 3 + Maven
- **Pros**: Fast startup, excellent native-image story, lower memory footprint.
- **Cons**: Different conventions (CDI, Panache, RESTEasy); native images are not needed for
  a local single-user app; fewer ready-made examples for this combination.
- **Why not**: Spring Boot's web/JPA/testing ecosystem is the most conventional fit for a
  small Java service, and the project's agent skills target Spring Boot patterns.

### Alternative 2: Plain Java 21 without a framework
- **Pros**: Smallest dependency surface; no framework magic.
- **Cons**: Hand-rolled HTTP server, JSON binding, validation, scheduling, dependency
  injection, persistence and error handling; much slower to reach a reliable v1.
- **Why not**: The framework removes infrastructure risk and keeps the code focused on
  ingestion and review.

### Alternative 3: PostgreSQL via Docker
- **Pros**: Production-grade concurrency, stronger operational story.
- **Cons**: Requires Docker and a running database before the app can start; more setup
  than a single local reader needs.
- **Why not**: H2 in file mode gives durable local storage with zero setup. Flyway
  migrations keep a later move to PostgreSQL straightforward.

### Alternative 4: Postgres + React/Next.js frontend
- **Pros**: Richer frontend tooling and component ecosystem.
- **Cons**: Two toolchains and a separate build/deploy step; disproportionate for one page
  of ranked cards and a settings sidebar.
- **Why not**: Static assets served by Spring keep the quickstart to one command and one
  process.

## Consequences

### Positive
- One command starts the whole app; no database or Node toolchain to install.
- Standard Spring layers make controllers, services and repositories easy to test.
- Flyway migrations keep the schema explicit and portable.
- Static dashboard needs no build step and benefits from the server's security headers.

### Negative
- H2 is not intended for multi-user or multi-process production use.
- The vanilla JS dashboard has no component framework or type checking.
- The Maven wrapper keeps a project-local dependency cache (via `.mvn/maven.config`) and
  the wrapper distribution in the user's home; sandboxed shells must set
  `MAVEN_USER_HOME`.
- Spring Boot 4 is newer than much online example code (Boot 3 patterns often differ, for
  example test annotations and Jackson 3 packages).

### Risks
- **Schema drift**: mitigated with `ddl-auto=validate` and Flyway migrations.
- **H2 file locking**: only one process can use the local file database at a time.
- **Migration cost later**: moving to PostgreSQL should only require a datasource change
  and any H2-specific SQL review; the schema is standard SQL.
