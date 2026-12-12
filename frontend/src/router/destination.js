const destinations = new Set(['home', 'profile', 'account', 'funds', 'market', 'watchlist'])

export function safeDestination(value) {
  if (value === 'market-detail') return 'market'
  return destinations.has(value) ? value : 'home'
}
