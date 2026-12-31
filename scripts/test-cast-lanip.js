'use strict';
const assert = require('assert');
const { _test } = require('../src/cast.js');
const { chooseLanIp, isUsableIpv4 } = _test;

// 같은 서브넷 Wi-Fi가 VPN/가상 인터페이스보다 우선
assert.strictEqual(chooseLanIp([
  { name: 'Tailscale', address: '100.64.0.2' },
  { name: 'Wi-Fi', address: '192.168.0.10' },
  { name: 'Ethernet', address: '10.0.0.5' },
], '192.168.0.20'), '192.168.0.10');
// 링크로컬/루프백 제외
assert.strictEqual(chooseLanIp([
  { name: 'Wi-Fi', address: '169.254.1.2' },
  { name: 'lo', address: '127.0.0.1' },
], '192.168.0.20'), '');
// 후보 없으면 빈 문자열
assert.strictEqual(chooseLanIp([], '192.168.0.20'), '');
assert.strictEqual(isUsableIpv4('192.168.0.10'), true);
assert.strictEqual(isUsableIpv4('0.0.0.0'), false);
assert.strictEqual(isUsableIpv4('::1'), false);
console.log('test-cast-lanip PASS');
