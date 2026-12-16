import request from '../utils/request'
export const listPositions = params => request.get('/positions', { params })
export const getPosition = id => request.get('/positions/' + id)
