FROM --platform=$BUILDPLATFORM golang:1.27.5-alpine AS builder
ARG TARGETOS TARGETARCH TARGETVARIANT
WORKDIR /src
COPY go.mod *.go ./
RUN mkdir -p /output/data && CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH GOARM=7 go build -trimpath -ldflags="-s -w" -o /output/relay .
FROM scratch
COPY --from=builder --chown=65532:65532 /output/ /
USER 65532:65532
EXPOSE 8787
VOLUME ["/data"]
ENTRYPOINT ["/relay", "-listen", ":8787", "-data", "/data"]
