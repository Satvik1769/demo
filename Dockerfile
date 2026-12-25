FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN ./gradlew dependencies -q --no-daemon > /dev/null
COPY src src
RUN ./gradlew bootJar -q --no-daemon

FROM eclipse-temurin:17-jre
RUN useradd --system app
USER app
COPY --from=build /src/build/libs/app.jar /app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app.jar"]
