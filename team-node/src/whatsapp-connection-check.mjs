// An authenticated read of the configured Meta sender. No message is sent or queued.
export async function checkWhatsAppConnection(config,fetchImpl=globalThis.fetch){
  const {whatsappToken:token,whatsappPhoneId:id,whatsappGraphVersion:version}=config;
  if(!token||!/^\d{1,40}$/.test(id)||!/^v\d+\.\d+$/.test(version))return {status:'not_configured'};
  try{
    const response=await fetchImpl(`https://graph.facebook.com/${version}/${id}?fields=id`,{
      method:'GET',headers:{Authorization:`Bearer ${token}`},redirect:'error',signal:AbortSignal.timeout(8000)
    });
    if(!response.ok){
      await response.body?.cancel();
      return {status:response.status===429?'rate_limited':[400,401,403,404].includes(response.status)?'rejected':'unavailable'};
    }
    const result=await response.json();
    return {status:result.id===id?'verified':'unavailable'};
  }catch{return {status:'unavailable'};}
}
