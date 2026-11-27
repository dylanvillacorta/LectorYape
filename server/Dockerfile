FROM golang:1.26.0-alpine AS builder

WORKDIR /src

COPY server/go.mod server/go.sum ./server/
WORKDIR /src/server
RUN go mod download

COPY server/ ./

ARG VERSION=dev
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w -X main.version=${VERSION}" -o /out/lectoryape-server ./cmd/server

FROM gcr.io/distroless/static-debian12:nonroot

COPY --from=builder /out/lectoryape-server /usr/local/bin/lectoryape-server

USER nonroot:nonroot
EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=5s --retries=3 \
  CMD ["/usr/local/bin/lectoryape-server", "-healthcheck"]

ENTRYPOINT ["/usr/local/bin/lectoryape-server"]
