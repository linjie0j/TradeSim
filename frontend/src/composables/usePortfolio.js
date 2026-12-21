import { shallowReactive, watch, onBeforeUnmount } from 'vue'
import { useAuth } from './useAuth'
import { fetchPortfolio } from '../api/portfolio'
import { resource } from '../utils/portfolioRequest'
export function usePortfolio(kind) {
  const {identityVersion,currentUser}=useAuth()
  const state=shallowReactive({data:null,error:null,loading:false})
  const actions=resource(state,()=>currentUser.value && identityVersion.value,(q,s)=>fetchPortfolio(kind,q,s))
  watch([identityVersion,()=>currentUser.value?.id],actions.clear,{flush:'sync'})
  onBeforeUnmount(actions.clear)
  return Object.assign(state,actions)
}
