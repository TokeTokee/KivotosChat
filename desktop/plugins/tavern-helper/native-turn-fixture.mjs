// Acceptance hook used by both native clients with the local model fixture.
registerRequestHook({before(event) {
  if (event.attempt) return {temperature:0.3, headers:{'X-Request-ID':'visible'}};
  return {
    messages:[{role:'system',content:'S'},{role:'user',content:'test'}],
    temperature:0.3,max_tokens:64,headers:{'X-Request-ID':'visible'}
  };
}});
