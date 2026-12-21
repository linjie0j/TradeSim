import groovy.json.JsonOutput
import groovy.json.JsonSlurper

def request = { String path, String cookie, String username ->
    def connection = (HttpURLConnection) new URL('http://127.0.0.1:11974/api/v1/' + path)
        .openConnection(Proxy.NO_PROXY)
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 4000
        connection.readTimeout = 35000
        connection.setRequestProperty('Origin', 'http://localhost:5173')
        if (cookie) connection.setRequestProperty('Cookie', cookie)
        if (username) {
            connection.requestMethod = 'POST'
            connection.doOutput = true
            connection.setRequestProperty('Content-Type', 'application/json')
            def body = JsonOutput.toJson([username: username, password: System.getenv('BENCH_PASSWORD')])
            connection.outputStream.withCloseable { it.write(body.getBytes('UTF-8')) }
        }
        int status = connection.responseCode
        SampleResult.responseCode = status.toString()
        def stream = status < 400 ? connection.inputStream : connection.errorStream
        byte[] body = stream?.withCloseable { it.bytes } ?: new byte[0]
        def code = body.length ? new JsonSlurper().parse(body).code : null
        SampleResult.setBytes((long)body.length)
        SampleResult.responseMessage = 'code=' + code
        SampleResult.successful = status >= 200 && status < 300 && code == 0
        return username && SampleResult.successful ? connection.getHeaderField('Set-Cookie').split(';', 2)[0] : null
    } finally {
        connection.disconnect()
    }
}

try {
    SampleResult.responseCode = 'network'
    def steps = System.getenv('P61_STEPS').split(',')
    def index = vars.get('index')
    int iteration = index == null ? ctx.threadNum : index as int
    def (group, label, path) = steps[iteration % steps.length].split(':', 3)
    def session = vars.get(group)
    if (!session) {
        SampleResult.sampleLabel = 'login/' + group
        int account = group == 'ordinary' ? 20 + ctx.threadNum : 1207
        session = request('auth/login', null, 'bench' + account)
        if (!session) {
            SampleResult.stopThread = true
            return
        }
        vars.put(group, session)
        vars.put('index', iteration.toString())
    } else {
        SampleResult.sampleLabel = group + '/' + label
        request(path, session, null)
        vars.put('index', (iteration + 1).toString())
    }
} catch (Exception ex) {
    SampleResult.successful = false
    if (!SampleResult.responseCode?.isInteger()) SampleResult.responseCode = 'network'
    SampleResult.responseMessage = ex.class.simpleName
}
return null
