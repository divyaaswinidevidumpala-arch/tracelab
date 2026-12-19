import assert from 'node:assert/strict'
import test from 'node:test'
import { getCurrentSourceLine, getReplayState, parseStackFrame } from './replayState.mjs'

const events = [
  { lineNumber: null, variablesJson: null, callStackJson: null },
  {
    lineNumber: 4,
    variablesJson: '{"total":"15"}',
    callStackJson: '["main@4","calculate@12"]',
  },
  { lineNumber: null, variablesJson: null, callStackJson: null },
  { lineNumber: 8, variablesJson: '{"total":"21"}', callStackJson: '["main@8"]' },
]

test('replays the latest real variable and call stack snapshot at a selected event', () => {
  assert.deepEqual(getReplayState(events, 2), {
    variables: { total: '15' },
    stack: ['main@4', 'calculate@12'],
  })
  assert.deepEqual(getReplayState(events, 3), {
    variables: { total: '21' },
    stack: ['main@8'],
  })
})

test('uses the nearest executed source line when the selected event has no line', () => {
  assert.equal(getCurrentSourceLine(events, 0), null)
  assert.equal(getCurrentSourceLine(events, 2), 4)
  assert.equal(getCurrentSourceLine(events, 3), 8)
})

test('parses each call-stack frame with its own source location', () => {
  assert.deepEqual(parseStackFrame('calculate@12'), {
    methodName: 'calculate',
    lineNumber: 12,
  })
  assert.deepEqual(parseStackFrame('nativeMethod'), {
    methodName: 'nativeMethod',
    lineNumber: null,
  })
})
