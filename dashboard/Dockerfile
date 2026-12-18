# Build the jar first: ./gradlew :dashboard:jar
FROM eclipse-temurin:25-jre
WORKDIR /app
COPY build/libs/binnacle-dashboard.jar .
ENV BINNACLE_DATA=/data/players.json
VOLUME /data
EXPOSE 8080
CMD ["java", "-jar", "binnacle-dashboard.jar"]
