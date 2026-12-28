// Passes MCP messages between Claude Desktop (stdin/stdout, one JSON message per
// line) and the server in YaBS (HTTP on this computer). No dependencies.
'use strict';
const http = require('http');
const path = require('path');
const readline = require('readline');

const offline = require(path.join(__dirname, 'offline.json'));
const url = new URL(process.env.YABS_API_URL || 'http://127.0.0.1:8737/mcp');
const key = (process.env.YABS_API_KEY || '').trim();

// the key and the data never leave this computer
if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost'].includes(url.hostname)) {
  console.error('YABS_API_URL must be an http address of this computer.');
  process.exit(1);
}

const write = (message) => process.stdout.write(JSON.stringify(message) + '\n');

function post(line) {
  return new Promise((resolve, reject) => {
    const body = Buffer.from(line, 'utf8');
    const request = http.request({
      host: '127.0.0.1', port: url.port || 80, path: url.pathname, method: 'POST', agent: false,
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
      write(JSON.parse(r.text));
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
