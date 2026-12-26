import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const secrets = __ENV.SECRETS;
const client = __ENV.CLIENT || 'smf-load';
const rate = Number(__ENV.RATE || 350);
const lines = Number(__ENV.LINES || 100000);
const port = __ENV.NCHF || 'https://localhost:21003';
const callsPerSession = 10;

const outcomes = new Counter('answers');

export const options = {
  discardResponseBodies: false,
  tlsAuth: [{ cert: open(`${secrets}/${client}.pem`), key: open(`${secrets}/${client}.key`) }],
  summaryTrendStats: ['med', 'p(90)', 'p(95)', 'p(99)', 'p(99.9)', 'max'],
  scenarios: {
    warm: { executor: 'constant-arrival-rate', exec: 'call', rate: Math.min(rate, 350), duration: '20s', preAllocatedVUs: 50, maxVUs: 100 },
    measured: { executor: 'constant-arrival-rate', exec: 'call', rate, duration: __ENV.DURATION || '60s', startTime: '25s', preAllocatedVUs: 100, maxVUs: 150 },
  },
  thresholds: {
    'http_req_duration{scenario:measured}': ['p(95)<40', 'p(99)<100'],
    'checks{scenario:measured}': ['rate>0.999'],
    'dropped_iterations{scenario:measured}': ['count==0'],
    ...Object.fromEntries([0, 200, 201, 204, 401, 403, 429, 503].map((status) => [`answers{scenario:measured,status:${status}}`, []])),
  },
};

const password = open(`${secrets}/${client}.password`);
const TOKEN_AGE = 120_000;

let token = null;
let renewAt = 0;

function currentToken() {
  if (Date.now() >= renewAt) {
    const answer = http.post(
      `${__ENV.IDENTITY || 'http://127.0.0.1:21016'}/realms/chargeline/protocol/openid-connect/token`,
      { grant_type: 'client_credentials', client_id: client, client_secret: password },
      { tags: { scenario: 'token' } },
    );
    token = answer.json('access_token');
    renewAt = Date.now() + TOKEN_AGE * (0.5 + Math.random());
  }
  return token;
}

let session = null;

function report(granted, asks) {
  const usage = { ratingGroup: 10 };
  if (asks) usage.requestedUnit = {};
  if (session.sequence > 1) {
    usage.usedUnitContainer = [{ localSequenceNumber: session.sequence, totalVolume: Math.floor(Math.random() * (granted + 1)) }];
  }
  return JSON.stringify({
    subscriberIdentifier: session.subscriber,
    invocationTimeStamp: new Date().toISOString(),
    invocationSequenceNumber: session.sequence,
    nfConsumerIdentification: { nodeFunctionality: 'SMF' },
    pDUSessionChargingInformation: { chargingId: session.charging },
    multipleUnitUsage: [usage],
  });
}

export function call() {
  if (session === null) {
    const line = 1 + Math.floor(lines * Math.random() ** 3);
    session = {
      subscriber: `imsi-${String(line).padStart(15, '0')}`,
      charging: Math.floor(Math.random() * 4294967295),
      sequence: 1,
      granted: 0,
      path: null,
    };
  }
  const last = session.path !== null && (session.sequence === callsPerSession || session.granted === 0);
  const path = session.path === null ? '/nchf-convergedcharging/v3/chargingdata' : `${session.path}/${last ? 'release' : 'update'}`;
  const answer = http.post(`${port}${path}`, report(session.granted, !last), {
    headers: { Authorization: `Bearer ${currentToken()}`, 'Content-Type': 'application/json' },
    tags: { name: session.path === null ? 'create' : last ? 'release' : 'update' },
  });
  const noQuota = answer.status === 403 && answer.json('cause') === 'QUOTA_LIMIT_REACHED';
  outcomes.add(1, { status: String(answer.status), scenario: exec.scenario.name });
  check(answer, { 'answered as expected': () => noQuota || answer.status === (session.path === null ? 201 : last ? 204 : 200) });
  if (last || answer.status === 0 || answer.status >= 400) {
    session = null;
    return;
  }
  session.path = session.path || answer.headers.Location;
  session.granted = answer.json('multipleUnitInformation.0.grantedUnit.totalVolume') || 0;
  session.sequence += 1;
}
