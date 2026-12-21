const destinations = new Set(['home', 'portfolio', 'profile', 'account', 'funds', 'market', 'watchlist', 'trade', 'orders', 'positions', 'trades'])

export function safeDestination(value) {
  if (value === 'market-detail') return 'market'
  return destinations.has(value) ? value : 'home'
}
