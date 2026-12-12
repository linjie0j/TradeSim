import request from '../utils/request'

const items = '/watchlist/me/items'
export const listItems = (pageNum, pageSize) => request.get(items, { params: { pageNum, pageSize } })
export const containsItem = id => request.get(items + '/' + id)
export const addItem = id => request.put(items + '/' + id)
export const removeItem = id => request.delete(items + '/' + id)
