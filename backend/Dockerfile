# syntax=docker/dockerfile:1

# ---- Build stage: compile and package the application with the Maven Wrapper ----
FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /workspace

# Copy build descriptors first so dependency downloads are cached as a layer
# and only re-run when pom.xml changes.
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline

COPY src src
# Tests run in CI; the image build only packages the application.
RUN ./mvnw -B -ntp package -DskipTests \
    && cp target/tps-*.jar app.jar

# Split the jar into layers, from the one that changes least (the libraries) to the one
# that changes on every commit (TPS's own classes). Each becomes an image layer: a new
# version only ships, and a server only downloads, the layers that changed.
RUN java -Djarmode=tools -jar app.jar extract --layers --destination extracted

# ---- Runtime stage: minimal JRE image, no build tools or sources ----
FROM eclipse-temurin:25-jre-alpine
WORKDIR /app

# Fixed facts about the image (OCI annotations). The version, the commit and the date are
# added by CI when it publishes the image (docker/metadata-action, release.yml).
LABEL org.opencontainers.image.title="tps-backend" \
      org.opencontainers.image.description="Transaction Processing System (TPS): financial transaction processing backend" \
      org.opencontainers.image.source="https://github.com/Kener-Cartagena/TPS" \
      org.opencontainers.image.documentation="https://github.com/Kener-Cartagena/TPS#readme"

# Security fixes Alpine published after the base image was built (the Image scan job
# found OpenSSL and BusyBox ones). The layer is rebuilt whenever the base image changes.
RUN apk upgrade --no-cache

RUN addgroup -S tps && adduser -S tps -G tps

COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

ENV SPRING_PROFILES_ACTIVE=prod

# JVM options for a small container: the free hosting plan of the demo has 512 MB and a
# tenth of a CPU (ADR 0013). The JVM reads this variable by itself.
#   -XX:+UseSerialGC          the collector for one small CPU: no background GC threads.
#   -XX:TieredStopAtLevel=1   only the quick JIT compiler (C1): the optimizing one (C2)
#                             competes with startup for the tenth of a CPU. Measured at
#                             0.1 CPU: startup 283 s -> 132 s; peak speed matters less.
#   -Xms64m -Xmx300m          a FIXED heap, the same when the AOT cache below is created
#                             and when it is used (see there). 300 MB of heap leaves the
#                             rest of 512 MB to classes, compiled code and threads.
#   -Xss512k                  smaller thread stacks (Tomcat runs many threads).
#   -XX:+ExitOnOutOfMemoryError  if memory still runs out, exit instead of limping on:
#                             the platform restarts the container.
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xms64m -Xmx300m -Xss512k -XX:+ExitOnOutOfMemoryError"

# AOT cache (Java 25, JEP 483/514/515): a training run starts the application once while
# the image is built, and the JVM records the classes it loaded and linked, and how its
# code behaved, in app.aot. Every later start reads them from there instead of doing that
# work again: on a small CPU share, that is most of the startup time (with the options
# above, measured at 0.1 CPU: 132 s -> 82 s; 283 s without either).
# The training run needs no database: it stops right after the Spring context is created
# (spring.context.exit=onRefresh), and Hibernate is told the dialect instead of asking
# the database. Its values exist only for this command; the image does not keep them.
# CAUTION: the cache only works with the JVM options it was created with. The heap
# settings above must not be changed at deployment (e.g. a -Xmx above 4 GB changes how
# the JVM addresses memory, and it then refuses to start): change them here and rebuild.
RUN java -XX:AOTCacheOutput=app.aot \
      -Dspring.context.exit=onRefresh \
      -Dspring.datasource.url=jdbc:postgresql://localhost:5432/training \
      -Dspring.flyway.enabled=false \
      -Dspring.jpa.hibernate.ddl-auto=none \
      -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
      -Dspring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect \
      -Dtps.security.jwt.secret=dHJhaW5pbmctb25seS10cmFpbmluZy1vbmx5LTAwMDA= \
      -Dtps.payments.provider.api-key=training-only \
      -Dtps.simulator.api-key=training-only \
      -Dtps.payments.worker.enabled=false \
      -Dtps.reconciliation.schedule.enabled=false \
      -jar app.jar

# Run as an unprivileged user, never as root. Everything above belongs to root: the
# application can read its files, not change them.
USER tps

EXPOSE 8080

ENTRYPOINT ["java", "-XX:AOTCache=app.aot", "-jar", "app.jar"]
