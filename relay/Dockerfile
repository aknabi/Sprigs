FROM --platform=$BUILDPLATFORM golang:1.27.5-alpine AS builder
ARG TARGETOS TARGETARCH TARGETVARIANT
WORKDIR /src
COPY go.mod go.sum *.go ./
COPY push/*.go ./push/
COPY ui ./ui/
RUN mkdir -p /output/data && chmod 0644 ui/legal/credits.txt && CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH GOARM=7 go build -trimpath -ldflags="-s -w" -o /output/relay .
FROM scratch
COPY --from=builder /src/ui/legal/credits.txt /usr/share/licenses/sprigs/credits.txt
COPY --from=builder /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
COPY --from=builder --chown=65532:65532 /output/ /
USER 65532:65532
EXPOSE 8787
VOLUME ["/data"]
ENTRYPOINT ["/relay", "-listen", ":8787", "-data", "/data"]
