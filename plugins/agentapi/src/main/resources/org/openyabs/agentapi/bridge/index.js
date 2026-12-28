// Passes MCP messages between Claude Desktop (stdin/stdout, one JSON message per
// line) and the server in YaBS (HTTP on this computer). No dependencies.
'use strict';
const http = require('http');
const path = require('path');
const readline = require('readline');

const offline = require(path.join(__dirname, 'offline.json'));
let url;
try {
  url = new URL(process.env.YABS_API_URL || 'http://127.0.0.1:8737/mcp');
} catch (e) {
  console.error('YABS_API_URL is not a valid URL.');
  process.exit(1);
}
const key = (process.env.YABS_API_KEY || '').trim();
const port = Number(url.port);

// the key and the data never leave this computer, and never go to a privileged port
if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(url.hostname)
    || !Number.isInteger(port) || port < 1024 || port > 65535) {
  console.error('YABS_API_URL must be an http://127.0.0.1:<port>/... address (port 1024-65535).');
  process.exit(1);
}
if (/[\r\n\x00-\x1f\x7f]/.test(key)) {
  console.error('YABS_API_KEY contains invalid control characters.');
  process.exit(1);
}

const REQUEST_TIMEOUT_MS = 150000;
const write = (message) => process.stdout.write(JSON.stringify(message) + '\n');

function post(line) {
  return new Promise((resolve, reject) => {
    const body = Buffer.from(line, 'utf8');
    const request = http.request({
      host: '127.0.0.1', port, path: url.pathname, method: 'POST', agent: false,
      timeout: REQUEST_TIMEOUT_MS,
      headers: {
        'Content-Type': 'application/json', 'Accept': 'application/json, text/event-stream',
        'Content-Length': body.length, 'Authorization': 'Bearer ' + key,
      },
    }, (response) => {
      const parts = [];
      response.on('data', (part) => parts.push(part));
      response.on('error', reject);
      response.on('end', () => resolve({ status: response.statusCode, text: Buffer.concat(parts).toString('utf8') }));
    });
    request.on('timeout', () => request.destroy(new Error('Request to YaBS timed out')));
    request.on('error', reject);
    request.end(body);
  });
}

function unavailable(message, reason) {
  const answer = { jsonrpc: '2.0', id: message.id };
  if (message.method === 'initialize') {
    answer.result = offline.initialize;
  } else if (message.method === 'tools/list') {
    answer.result = offline.tools;
  } else if (message.method === 'ping') {
    answer.result = {};
  } else if (message.method === 'tools/call') {
    answer.result = { content: [{ type: 'text', text: reason }], isError: true };
  } else {
    answer.error = { code: -32000, message: reason };
  }
  return answer;
}

async function handle(line) {
  let message;
  try {
    message = JSON.parse(line);
  } catch (e) {
    write({ jsonrpc: '2.0', id: null, error: { code: -32700, message: 'Parse error' } });
    return;
  }
  const expectsAnswer = message && message.id !== undefined && message.method !== undefined;
  try {
    const r = await post(line);
    if (r.status === 200) {
      try {
        write(JSON.parse(r.text));
      } catch (e) {
        if (expectsAnswer) {
          write(unavailable(message, 'YaBS returned an unexpected non-JSON response.'));
        }
      }
    } else if (expectsAnswer && r.status !== 202) {
      let reason = 'YaBS answered with status ' + r.status + '.';
      try { reason = JSON.parse(r.text).error || reason; } catch (e) { /* no JSON */ }
      write(unavailable(message, reason));
    }
  } catch (e) {
    if (expectsAnswer) {
      write(unavailable(message, e.code === 'ECONNREFUSED'
        ? 'YaBS is not running, or the interface is switched off (YaBS: Settings > Plugins > AI agents). Ask the user to start it.'
        : 'The connection to YaBS was lost. A change may have been made: check before you try again.'));
    }
  }
}

readline.createInterface({ input: process.stdin, terminal: false }).on('line', (line) => {
  if (line.trim()) {
    handle(line);
  }
});
