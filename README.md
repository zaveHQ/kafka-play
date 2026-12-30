# kafka-play
KafkaPlay is a lightweight playground repository that demonstrates core Apache Kafka operations such as producing messages, consuming records, and managing offsets. It is intended for learning, quick validation, and basic functional testing without production-level complexity.

## Run

Requires Docker with Compose. Use `docker-compose` in place of `docker compose` if you run the standalone binary.

```bash
# Development (frontend with hot reload)
docker compose up --build

# Production build
docker compose -f docker-compose.yml up --build
```

Open http://localhost. Nginx serves the UI and proxies `/api/` to the backend.

## Test

Requires JDK 21 or newer.

```bash
./mvnw clean test
```
