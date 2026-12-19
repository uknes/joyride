import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createContext, runInContext} from 'node:vm';
import {randomUUID} from 'node:crypto';
import timing from '../kernel/runtime/skydive/timing.json' with {type:'json'};

// Mirror the Android QuickJS host's module concatenation. Native alarms and
// device RPCs are fakes; this exercises the real embedded protocol bridge.
const source = ['commands','android','session','peer'].map(name =>
  readFileSync(new URL('../kernel/runtime/skydive/' + name + '.mjs', import.meta.url), 'utf8')
    .split('\n').filter(line => !line.startsWith('import '))
    .map(line => line.replace(/^export /, '')).join('\n')).join('\n');
function harness() {
  const alarms = new Map(), ends = [], sent = [], calls = [];
  let ready = 0;
  const context = createContext({
    timing, randomUUID, utf8Size: value => Buffer.byteLength(value),
    alarm: (id, ms) => alarms.set(id, ms), cancelAlarm: id => alarms.delete(id),
    activate: () => ready++,
    endCall: (...args) => ends.push(args),
    sendMessage: value => sent.push(JSON.parse(value)),
    dispatch: (...args) => calls.push(args),
  });
  runInContext(source, context);
  const post = (type, value, id) => context.receiveNative({type, value, id});
  const pump = async (type,value,id) => {
    context.takeMessage = () => JSON.stringify({type,value,id});
    context.pump();
    await new Promise(resolve => setImmediate(resolve));
  };
  const start = async () => {
    await post('start', {task:'', id:'test', ink:true});
    await post('event', JSON.stringify({type:'session.created', session:{id:'test'}}));
  };
  const frame = (stamp, window) => post('frame', {
    frame_id:stamp, input_video_capture_ntp_ms:stamp, input_window:window, width:540, height:1200,
  });
  const picture = () => context.call(null, {method:'skydive_frame'});
  const expire = async () => {
    const [id] = alarms.keys();
    assert.ok(id);
    alarms.delete(id);
    await post('alarm', undefined, id);
  };
  return {post, pump, start, frame, picture, expire, alarms, ends, sent, calls, ready:() => ready};
}

test('Android bridge recovers the same voice session, discards cached pictures and does not replay input', async () => {
  const h = harness();
  await h.start();
  assert.equal(h.ready(), 1);
  await h.frame(100, 1);
  assert.equal((await h.picture()).frame_id, 100);
  await h.post('connection','disconnected');
  assert.equal(await h.picture(), undefined);
  // A server update received during recovery must not execute against the last picture.
  const command = (seq, stamp) => JSON.stringify({type:'computer.commands', batch_seq:seq,
    updates:[{op:'ready', command_id:'click'+seq, input_video_capture_ntp_ms:stamp,
      command:{type:'computer.click',x:10,y:10}}]});
  await h.post('event', command(0,100));
  assert.equal(h.sent[0].results[0].status,'skipped');
  assert.deepEqual([...h.alarms.values()], [timing.transport.skydiveHandshakeMs]);
  await h.post('connection','disconnected');
  assert.equal(h.alarms.size, 1);
  await h.post('connection','connected');
  assert.equal(await h.picture(), undefined);
  assert.equal(h.alarms.size, 0);
  await h.post('event', command(1,100));
  assert.equal(h.sent[1].results[0].status,'skipped');
  await h.frame(101, 2);
  assert.equal((await h.picture()).input_window, 2);
  assert.equal(h.ready(), 1);
  assert.deepEqual(h.ends, []);
  assert.equal(h.sent.length, 2);
  assert.deepEqual(h.calls, []);
});

test('Android bridge reports a bounded recovery timeout distinctly and will not reactivate', async () => {
  const h = harness();
  await h.start();
  await h.post('connection','disconnected');
  await h.expire();
  assert.deepEqual(h.ends, [[true,false,true,'']]);
  await h.post('connection','connected');
  assert.equal(h.ready(), 1);
  assert.equal(h.alarms.size, 0);
  assert.deepEqual(h.sent, []);
});

test('startup stages have separate budgets; session and recovery limits remain unchanged', () => {
  const t = timing.transport;
  assert.equal(t.skydiveHandshakeMs, 15000);
  assert.equal(t.skydiveCallMs, 600000);
  assert.ok(t.skydiveIceGatherMs > 5000);
  assert.ok(t.skydiveSignalingMs > t.skydiveHandshakeMs);
  assert.ok(t.skydiveStartupMs >= t.skydiveIceGatherMs + t.skydiveSignalingMs + 2*t.skydiveSdpMs);
  assert.ok(t.skydiveStartupMs < t.skydiveCallMs);
});


test('the embedded pump distinguishes usage exhaustion, access refusal and rate limits', async () => {
  for (const [code, expected] of [
    ['quota_exceeded', [true,false,false,'quota']],
    ['usage_limit_reached', [true,false,false,'quota']],
    ['rate_limit_exceeded', [true,false,false,'rate']],
    ['access_denied', [true,true,false,'']],
  ]) {
    const h = harness();
    await h.post('start', {task:'', id:'test'});
    await h.pump('event', JSON.stringify({type:'error', error:{code}}));
    assert.deepEqual(h.ends, [expected]);
    assert.equal(h.ready(), 0);
    assert.deepEqual(h.sent, []);
  }
  const active = harness();
  await active.start();
  await active.pump('event', JSON.stringify({type:'error',error:{code:'quota_exceeded'}}));
  assert.deepEqual(active.ends, [[true,false,false,'quota']]);
});
