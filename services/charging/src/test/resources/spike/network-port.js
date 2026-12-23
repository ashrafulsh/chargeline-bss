import { check } from "k6";
import http from "k6/http";

const arrival = { executor: "constant-arrival-rate", rate: 700, timeUnit: "1s", preAllocatedVUs: 50, maxVUs: 200 };

export const options = {
  tlsAuth: [{ cert: open(__ENV.CERTIFICATE), key: open(__ENV.KEY) }],
  scenarios: {
    warm: { ...arrival, duration: "10s" },
    measured: { ...arrival, duration: "60s", startTime: "10s" },
  },
  summaryTrendStats: ["min", "med", "p(90)", "p(95)", "p(99)", "p(99.9)", "max"],
  thresholds: {
    checks: ["rate==1"],
    "http_req_duration{scenario:measured}": ["p(99)<20"],
    "http_reqs{scenario:measured}": ["rate>0"],
    dropped_iterations: ["count==0"],
  },
};

export default function () {
  const answer = http.get(__ENV.URL);
  check(answer, {
    "status is 200": (r) => r.status === 200,
    "protocol is HTTP/2.0": (r) => r.proto === "HTTP/2.0",
  });
}
