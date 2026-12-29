import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const secrets = __ENV.SECRETS;
const client = __ENV.CLIENT || 'load-intake';
const rate = Number(__ENV.RATE || 420);
const lines = Number(__ENV.LINES || 100000);
const mediation = __ENV.MEDIATION || 'http://127.0.0.1:21004';
const batch = 500;
const run = Date.now().toString(36);

const results = new Counter('records');

export const options = {
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    intake: { executor: 'constant-arrival-rate', rate: Math.ceil((rate * 60) / batch), timeUnit: '60s', duration: __ENV.DURATION || '60s', preAllocatedVUs: 8, maxVUs: 32 },
  },
  thresholds: {
    checks: ['rate==1'],
    dropped_iterations: ['count==0'],
    ...Object.fromEntries(['ACCEPTED', 'DUPLICATE', 'SUSPENDED'].map((result) => [`records{result:${result}}`, []])),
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
    );
    token = answer.json('access_token');
    renewAt = Date.now() + TOKEN_AGE * (0.5 + Math.random());
  }
  return token;
}

function record(name) {
  const seconds = Math.floor(Math.random() * 600);
  return {
    recordId: name,
    identifierKind: 'SUPI',
    identifier: `imsi-${String(1 + Math.floor(lines * Math.random() ** 3)).padStart(15, '0')}`,
    ratingGroup: '10',
    start: new Date(Date.now() - (seconds + Math.floor(Math.random() * 3600)) * 1000).toISOString().replace(/\.\d+/, ''),
    seconds: String(seconds),
    uplink: String(Math.floor(Math.random() * 1e6)),
    downlink: String(Math.floor(Math.random() * 1e7)),
    network: '00101',
    chargingId: `ch-${name}`,
    part: '1',
    last: 'F',
  };
}

export default function () {
  const records = Array.from({ length: batch }, (_, place) => record(`${run}-${__VU}-${__ITER}-${place}`));
  const answer = http.post(`${mediation}/api/mediation/v1/usage-events`, JSON.stringify({ source: 'LD-PGW-01', records }), {
    headers: { Authorization: `Bearer ${currentToken()}`, 'Content-Type': 'application/json' },
    tags: { name: 'usage-events' },
  });
  const taken = check(answer, { 'the batch was taken': () => answer.status === 200 });
  if (taken) answer.json('items').forEach(({ result }) => results.add(1, { result }));
}
