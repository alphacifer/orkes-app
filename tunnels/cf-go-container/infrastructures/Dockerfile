FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY cmd ./cmd
COPY internal ./internal
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /orkes-tunnel ./cmd/orkes-tunnel

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /orkes-tunnel /orkes-tunnel
EXPOSE 8080
ENTRYPOINT ["/orkes-tunnel", "serve"]
