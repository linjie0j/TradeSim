const destinations = new Set(['home', 'profile', 'account'])

export function safeDestination(value) {
  return destinations.has(value) ? value : 'home'
}
