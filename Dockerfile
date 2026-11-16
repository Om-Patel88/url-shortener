FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# Resolve dependencies first so this layer is cached until the pom changes.
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src src
RUN ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --no-create-home app
COPY --from=build /app/target/url-shortener-*.jar app.jar
USER app
EXPOSE 8080
# The free hosting tiers give us 512 MB, so keep the heap well under that.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC"
ENTRYPOINT ["java", "-jar", "app.jar"]
