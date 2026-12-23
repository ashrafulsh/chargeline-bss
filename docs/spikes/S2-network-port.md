# S2: One process, one port for people and one for the network

**Result: PASS**, 2026-12-23

## Question

Can one Spring Boot 4.2 process serve an internal HTTP port and a second port for network functions, with HTTP/2 and client certificates?

## Result

| Check | Pass mark | Measured |
|---|---|---|
| p99 of an empty handler at 700 requests a second | under 20 ms | 0.79, 0.87 and 0.71 ms, median **0.79 ms** |
| Protocol that k6 reports | `HTTP/2.0` | in every answer, 147,004 requests in three runs, none dropped |
| Call without a certificate | fails in the handshake | alert `certificate_required` |
| Certificate of another authority with the same name, expired certificate | fail in the handshake | alert `certificate_unknown` |
| Paths of one port on the other | not reachable | 400 or 404 in both directions |

## Method

The test starts one Tomcat with two connectors. The second one speaks TLS 1.2 and 1.3 with HTTP/2 and requires a client certificate. A filter compares the port of each request with its path and answers 404 when they do not belong together. The paths are also tried with `..`, `;`, `//` and `%2e`.

k6, installed at `/usr/bin/k6`, sends 700 requests a second for 60 seconds after a warm-up of 10 seconds, three times. The certificates are made for the test by `keytool` and are never part of the repository.

## Controls

- The same k6 script with the certificate of the other authority gets no answer at all: 0 checks passed, 97,994 failed.
- Taking out the port filter, or making the certificate optional, made the tests fail. This was tried once by hand and is not part of the suite.

## What we learned

- **The second connector gets none of the `server.*` settings of Spring Boot.** Time limits, size limits, virtual threads and the bind address have to be set on it by hand. A test shows this for the connection time limit. The charging feature sets each one and tests it.
- The fallback, a second process for the network port, was not needed.

## Limits

The handler is empty, so this measures the port and not charging. k6 and the server ran on the same laptop.

`GET /spike/ping` exists in test code only and is in no jar.

## Raw data

[data/s2](data/s2) holds the k6 summary of each run and the load average before and after. The p99 above is the value `http_req_duration{scenario:measured}`. Versions are in [data/versions.txt](data/versions.txt), test counts in [data/tests.txt](data/tests.txt). Test: `NetworkPortSpikeIT`.
