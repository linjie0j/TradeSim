import groovy.json.*
def request={String path, Object body->
 def h=(HttpURLConnection)new URL('http://127.0.0.1:11974/api/v1/'+path).openConnection(Proxy.NO_PROXY)
 h.instanceFollowRedirects=false
 h.connectTimeout=4000;h.readTimeout=30000
 h.setRequestProperty('Origin','http://localhost:5173')
 h.setRequestProperty('Content-Type','application/json')
 if(vars.get('session'))h.setRequestProperty('Cookie',vars.get('session'))
 if(body!=null){
   h.requestMethod='POST';h.doOutput=true
   h.setRequestProperty('Idempotency-Key',UUID.randomUUID().toString())
   if(path in ['orders','orders/sell'])h.setRequestProperty('X-Expected-Account-Id',vars.get('acct'))
   h.outputStream.withCloseable{it.write(body.getBytes('UTF-8'))}
 }
 int status=h.responseCode
 def stream=status<400?h.inputStream:h.errorStream
 def bytes=stream?.bytes
 def result=bytes?new JsonSlurper().parse(bytes):[:]
 SampleResult.setBytes((long)(bytes?.length?:0))
 SampleResult.responseCode=status.toString()
 SampleResult.responseMessage='code='+result.code
 SampleResult.successful=status>=200 && status<300 && result.code==0
 if(path=='auth/login' && SampleResult.successful)vars.put('session',h.getHeaderField('Set-Cookie').split(';')[0])
 return result.data
}
try{
 if(!vars.get('session')){
  SampleResult.sampleLabel='login'
  def id=props.get('user') as int
  if(id<1200)id+=ctx.threadNum
  vars.put('acct',String.valueOf(id*1000000L+(System.getenv('ACCOUNT') as long)))
  vars.put('order',String.valueOf(id*1000000L+(System.getenv('ORDER') as long)))
  vars.putObject('paths',new JsonSlurper().parseText(System.getenv('ROUTES')))
  vars.putObject('cycle',System.getenv('CYCLE').split(','))
  vars.putObject('i',0)
  request('auth/login',JsonOutput.toJson([username:'bench'+id,password:System.getenv('BENCH_PASSWORD')]))
  if(!SampleResult.successful)SampleResult.stopThread=true
 }else{
  def seq=vars.getObject('cycle')
  int i=vars.getObject('i')
  def label=seq[i%seq.size()]
  vars.putObject('i',i+1)
  SampleResult.sampleLabel=label
  def path=vars.getObject('paths')[label].replace('@',vars.get('order')).replace('#',vars.get('cancel')?:'0')
  def body=null
  if(label in ['buy','sell','quote','ask']) body=JsonOutput.toJson([securityId:System.getenv('SEC'),orderPrice:'10.00',orderQuantity:100])
  if(label in ['deposit','withdraw'])body='{"amount":"1.00"}'
  if(label=='cancel')body=''
  def data=request(path,body)
  if(label in ['buy','sell'] && SampleResult.successful)vars.put('cancel',data.orderId.toString())
  if(label in ['quote','ask'] && data?.canSubmit!=true)SampleResult.successful=false
 }
}catch(Exception ex){
 SampleResult.successful=false;SampleResult.responseCode='network';SampleResult.responseMessage=ex.class.simpleName
}
return null