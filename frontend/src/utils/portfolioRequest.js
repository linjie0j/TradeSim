export function resource(state,owner,fetcher) {
  let active
  function clear(){
    active?.abort()
    active=null
    Object.assign(state,{data:null,error:null,loading:false})
  }
  async function run(query={}) {
    clear()
    const ticket=active=new AbortController()
    const identity=owner()
    if(identity==null) return
    const current=()=>ticket===active && owner()===identity
    state.loading=true
    try{
      const data=await fetcher(query,ticket.signal)
      if(current()) state.data=data
    }catch(error){
      if(current()) state.error=error
    }finally{
      if(current()) state.loading=false
    }
  }
  return {run,clear}
}
