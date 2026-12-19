function parseVariables(value, fallback) {
  if (!value) return fallback
  try {
    const parsed = JSON.parse(value)
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed
    }
  } catch {
    return fallback
  }
  return fallback
}

function parseStack(value, fallback) {
  if (!value) return fallback
  try {
    const parsed = JSON.parse(value)
    if (Array.isArray(parsed) && parsed.every((frame) => typeof frame === 'string')) {
      return parsed
    }
  } catch {
    return fallback
  }
  return fallback
}

export function getReplayState(events, step) {
  let variables = {}
  let stack = []
  for (let index = 0; index <= step && index < events.length; index += 1) {
    variables = parseVariables(events[index].variablesJson, variables)
    stack = parseStack(events[index].callStackJson, stack)
  }
  return { variables, stack }
}

export function getCurrentSourceLine(events, step) {
  for (let index = Math.min(step, events.length - 1); index >= 0; index -= 1) {
    if (events[index].lineNumber !== null) return events[index].lineNumber
  }
  return null
}

export function parseStackFrame(frame) {
  const separator = frame.lastIndexOf('@')
  if (separator < 0) return { methodName: frame, lineNumber: null }
  const lineNumber = Number(frame.slice(separator + 1))
  return {
    methodName: frame.slice(0, separator),
    lineNumber: Number.isInteger(lineNumber) && lineNumber > 0 ? lineNumber : null,
  }
}
