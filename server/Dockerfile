FROM golang:1.27-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download && go mod verify
COPY *.go schema.sql ./
COPY dashboard ./dashboard
RUN go test ./... && CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /campus .

FROM alpine:3.23
RUN apk add --no-cache ca-certificates && adduser -D -H -u 10001 campus
COPY --from=build /campus /usr/local/bin/campus
USER campus
EXPOSE 18781
ENTRYPOINT ["/usr/local/bin/campus"]
