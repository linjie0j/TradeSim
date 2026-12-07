const destinations = new Set(['home', 'profile', 'account', 'funds'])

export function safeDestination(value) {
  return destinations.has(value) ? value : 'home'
}
