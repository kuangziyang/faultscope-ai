FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/faultscope-server-0.1.0-SNAPSHOT.jar /app/faultscope-server.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/faultscope-server.jar"]
