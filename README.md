# Minecraft Utilities - Backend

API for Minecraft player data (skins, capes, profiles), Java/Bedrock server status and previews.

## Users

Use the API at [mc.fascinated.cc/api](https://mc.fascinated.cc/api).

## Prerequisites

- Java 25
- Redis
- S3-compatible storage (e.g. RustFS)

Optional: MaxMind license.

## Configuration

On first run without `application.yml` in the working directory, the app copies the default config and exits. Edit it (Redis, S3, `public-url`, and optionally MaxMind, `metrics-token`) and run again.

## Running

**Local:** `mvn package` then `java -jar target/Minecraft-Utilities.jar` (with `application.yml` in the current directory).

**Docker:** `docker build -t mcutils-backend .` then run the image; mount or override config as needed (e.g. bind-mount `application.yml`).

## On-demand CPU profiling

After deploying the JDK image, run these commands on the Docker host as an operator with container access. No profiler port or startup flag is needed. Set `container` to the backend container name or ID.

```sh
docker exec "$container" mcutils-jfr start
docker exec "$container" mcutils-jfr status
```

The default recording uses the JFR profile settings for ten minutes with a 256 MiB retention target. Allow extra disk space for the recording repository and final export. For a shorter capture use `mcutils-jfr start 60s`. Use `docker exec "$container" mcutils-jfr stop` to finish early.

Wait until status shows the mcutils recording has ended. A zero-byte file during recording is normal. Copy the recording before replacing the container. Treat it as sensitive diagnostic data and use a private directory on the host.

```sh
out=$(mktemp -d)
docker cp "$container:/tmp/mcutils-jfr/backend.jfr" "$out/backend.jfr"
jfr summary "$out/backend.jfr"
jfr view hot-methods "$out/backend.jfr"
jfr view allocation-by-site "$out/backend.jfr"
```

Use JDK 25 for analysis. Once the copy is verified, run `docker exec "$container" rm /tmp/mcutils-jfr/backend.jfr` to allow another recording.

## API docs

API documentation is available [here](https://mc.fascinated.cc/api/swagger-ui.html) or at `/swagger-ui.html` when running locally.

## License

See [LICENSE](LICENSE).
