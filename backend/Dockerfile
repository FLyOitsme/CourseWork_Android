FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN chmod +x gradlew && ./gradlew bootJar --no-daemon
RUN mkdir /jars && find . -path '*/build/libs/*-0.1.0.jar' -exec cp {} /jars/ \; \
    && javac -d /jars docker/Healthcheck.java

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /jars/ /app/
ENTRYPOINT ["sh", "-c", "exec java -jar /app/${SERVICE}-0.1.0.jar"]
