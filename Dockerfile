# syntax=docker/dockerfile:1
#
# 멀티모듈 Gradle 빌드용 공용 Dockerfile.
# 어떤 실행 서비스를 빌드할지는 build arg MODULE 로 결정한다.
#   MODULE=api-gateway | portal | ai
# (stock-advisor 는 라이브러리 모듈이라 단독 실행 대상 아님 — portal 에 포함됨)
#
# docker-compose 에서 build.args.MODULE 로 주입한다.

# ---------- build stage ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# gradle 캐시 활용: 래퍼/설정 먼저 복사
COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x gradlew

# 소스 복사 (common + 전체 service). .dockerignore 가 build/.gradle/.git 제외
COPY common ./common
COPY service ./service

ARG MODULE
RUN test -n "$MODULE" || (echo "ERROR: build arg MODULE 필요 (api-gateway|portal|ai)" && exit 1)

# 해당 모듈의 bootJar 만 빌드 (필요한 의존 모듈만 함께 컴파일됨)
RUN ./gradlew :service:${MODULE}:bootJar -x test --no-daemon \
 && cp "$(ls service/${MODULE}/build/libs/*.jar | grep -v plain | head -n1)" /app/app.jar

# ---------- runtime stage ----------
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/app.jar app.jar

# 서비스별 포트는 compose 에서 매핑. 기본 컨테이너 포트는 애플리케이션 설정을 따른다.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
