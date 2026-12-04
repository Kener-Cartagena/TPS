// =============================================================================
// Performance baseline (k6): how fast the production image answers under a steady,
// moderate load, one kind of operation after another. Not a stress test: it gives
// numbers to compare from one version to the next, and fails if they get much worse.
//
// A 15 s warm-up (every operation, not measured: the JVM compiles the hot code first),
// then four scenarios of 30 s each, one after the other:
//   deposits    10 users depositing into 20 accounts           (each deposit also locks
//                                                               SETTLEMENT-HNL: see
//                                                               docs/ledger.md)
//   transfers    5 users moving money between the same 2       (every request waits
//                accounts                                       for the same row locks)
//   payments     5 users paying through the simulated provider (an HTTP call per payment)
//   reads       10 users reading balances and transaction lists
//
// Every request must succeed (a 409 from lock contention counts as a failure), and the
// 95th percentile of each operation must stay under its threshold (see `thresholds`).
// The numbers of a run are in docs/testing.md#performance-baseline.
//
// Usage, from the repository root, with the stack running (docker compose --profile app up):
//   docker run --rm --network host -v "$PWD/backend/src/test/k6:/scripts" \
//     grafana/k6 run /scripts/baseline.js
// Settings (environment variables, -e NAME=value): BASE_URL (http://localhost:8080),
// ADMIN_USERNAME (admin), ADMIN_PASSWORD (admin-local-password), SUMMARY_DIR (none:
// where to write k6-summary.md and k6-summary.json).
// =============================================================================
import http from 'k6/http';
import exec from 'k6/execution';
import { check, fail } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API = `${BASE_URL}/api/v1`;
const ACCOUNTS = 20;
const WARMUP = 15; // seconds
const PHASE = 30; // seconds per scenario
const OPERATIONS = ['deposit', 'transfer', 'payment', 'balance', 'list'];

// Scenario n starts after the warm-up and the n scenarios before it, 2 s apart.
function start(n) {
  return `${WARMUP + 2 + n * (PHASE + 2)}s`;
}

// 95th percentile per operation, in ms. Guardrails, not targets: about three times what
// was measured (docs/testing.md#performance-baseline), so only a real regression fails.
const P95_LIMITS = { deposit: 600, transfer: 600, payment: 400, balance: 100, list: 150 };

const thresholds = { 'http_req_failed{phase:load}': ['rate<0.01'] };
for (const op of OPERATIONS) {
  thresholds[`http_req_duration{op:${op}}`] = [`p(95)<${P95_LIMITS[op]}`];
  // Also makes k6 count the requests of each operation, for the summary.
  thresholds[`http_reqs{op:${op}}`] = ['count>0'];
}

export const options = {
  scenarios: {
    warmup: { executor: 'constant-vus', exec: 'warmup', vus: 5, duration: `${WARMUP}s` },
    deposits: { executor: 'constant-vus', exec: 'deposit', vus: 10, duration: `${PHASE}s`, startTime: start(0) },
    transfers: { executor: 'constant-vus', exec: 'transfer', vus: 5, duration: `${PHASE}s`, startTime: start(1) },
    payments: { executor: 'constant-vus', exec: 'payment', vus: 5, duration: `${PHASE}s`, startTime: start(2) },
    reads: { executor: 'constant-vus', exec: 'read', vus: 10, duration: `${PHASE}s`, startTime: start(3) },
  },
  thresholds,
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

// ---- Setup: users and accounts, before the load ----------------------------------

function post(path, body, token, key, tags) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (key) headers['Idempotency-Key'] = key;
  return http.post(`${API}${path}`, JSON.stringify(body), { headers, tags: tags || { phase: 'setup' } });
}

function expectStatus(response, status, what) {
  if (response.status !== status) {
    fail(`${what}: expected HTTP ${status}, got ${response.status}: ${response.body}`);
  }
  return response.json();
}

function login(username, password) {
  return expectStatus(post('/auth/tokens', { username, password }), 200, 'login').accessToken;
}

function randomKey() {
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

function openAccount(token, deposit) {
  const holder = expectStatus(post('/account-holders', {
    holderType: 'PERSON', fullName: 'Load Test', documentType: 'DNI',
    documentNumber: `0801${Math.floor(100000000 + Math.random() * 899999999)}`,
  }, token), 201, 'holder');
  const account = expectStatus(post('/accounts', { holderId: holder.id, type: 'SAVINGS', currency: 'HNL' }, token),
    201, 'account');
  expectStatus(post('/deposits', { accountId: account.id, amount: deposit, currency: 'HNL' }, token, randomKey()),
    201, 'opening deposit');
  return account.id;
}

export function setup() {
  const admin = login(__ENV.ADMIN_USERNAME || 'admin', __ENV.ADMIN_PASSWORD || 'admin-local-password');
  const username = `load-operator-${randomKey()}`.slice(0, 40);
  const password = `load-${randomKey()}-${randomKey()}`;
  expectStatus(post('/users', { username, fullName: 'Load Test Operator', password, role: 'OPERATOR' }, admin),
    201, 'operator');
  const token = login(username, password);
  const accounts = [];
  for (let i = 0; i < ACCOUNTS; i++) {
    accounts.push(openAccount(token, '1000000.00'));
  }
  const hot = [openAccount(token, '1000000.00'), openAccount(token, '1000000.00')];
  return { token, accounts, hot };
}

// ---- The scenarios ---------------------------------------------------------------

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

function created(response, op) {
  check(response, { [`${op}: 201 Created`]: (r) => r.status === 201 });
}

// The requests of the warm-up are tagged apart, so no measured number includes them.
function tagsFor(op) {
  return exec.scenario.name === 'warmup' ? { phase: 'warmup' } : { op, phase: 'load' };
}

export function warmup(data) {
  deposit(data);
  transfer(data);
  payment(data);
  read(data);
}

export function deposit(data) {
  const response = post('/deposits', { accountId: pick(data.accounts), amount: '10.00', currency: 'HNL' },
    data.token, randomKey(), tagsFor('deposit'));
  created(response, 'deposit');
}

export function transfer(data) {
  const [a, b] = Math.random() < 0.5 ? data.hot : [data.hot[1], data.hot[0]];
  const response = post('/transfers', {
    sourceAccountId: a, destinationAccountId: b, amount: '1.00', currency: 'HNL',
  }, data.token, randomKey(), tagsFor('transfer'));
  created(response, 'transfer');
}

export function payment(data) {
  const response = post('/payments', {
    sourceAccountId: pick(data.accounts), amount: '5.00', currency: 'HNL',
    beneficiary: { name: 'Water Company', accountNumber: 'HN00BANK00001234' },
  }, data.token, randomKey(), tagsFor('payment'));
  created(response, 'payment');
}

export function read(data) {
  const params = { headers: { Authorization: `Bearer ${data.token}` } };
  const account = pick(data.accounts);
  const balance = http.get(`${API}/accounts/${account}/balance`,
    Object.assign({ tags: tagsFor('balance') }, params));
  check(balance, { 'balance: 200 OK': (r) => r.status === 200 });
  const list = http.get(`${API}/transactions?accountId=${account}&size=20`,
    Object.assign({ tags: tagsFor('list') }, params));
  check(list, { 'list: 200 OK': (r) => r.status === 200 });
}

// ---- Summary: a Markdown table for the run page ----------------------------------

function ms(value) {
  return value === undefined ? '-' : `${value.toFixed(1)} ms`;
}

export function handleSummary(data) {
  const rows = OPERATIONS.map((op) => {
    const metric = data.metrics[`http_req_duration{op:${op}}`];
    const values = metric ? metric.values : {};
    const passed = metric && metric.thresholds
      ? Object.values(metric.thresholds).every((t) => t.ok) : false;
    const requests = data.metrics[`http_reqs{op:${op}}`];
    return `| ${op} | ${requests ? requests.values.count : '-'} | ${ms(values.med)} | ${ms(values['p(95)'])} `
      + `| ${ms(values['p(99)'])} | ${ms(values.max)} | ${P95_LIMITS[op]} ms ${passed ? '✅' : '❌'} |`;
  });
  const failed = data.metrics['http_req_failed{phase:load}'];
  const failureRate = failed ? (failed.values.rate * 100).toFixed(2) : '0.00';
  const markdown = [
    '## Performance baseline (k6)',
    '',
    '| Operation | Requests | Median | p95 | p99 | Max | p95 under |',
    '|---|---:|---:|---:|---:|---:|:-:|',
    ...rows,
    '',
    `Failed requests under load: ${failureRate} %. Thresholds: p95 per operation, under 1 % failed.`,
    '',
  ].join('\n');
  const out = { stdout: `${markdown}\n` };
  if (__ENV.SUMMARY_DIR) {
    out[`${__ENV.SUMMARY_DIR}/k6-summary.md`] = markdown;
    out[`${__ENV.SUMMARY_DIR}/k6-summary.json`] = JSON.stringify(data, null, 2);
  }
  return out;
}
