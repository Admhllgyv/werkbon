// An authenticated read of the configured Meta sender. No message is sent or queued.
export async function checkWhatsAppConnection(config,fetchImpl=globalThis.fetch){
  const {whatsappToken:token,whatsappPhoneId:id,whatsappGraphVersion:version}=config;
  if(!token||!/^\d{1,40}$/.test(id)||!/^v\d+\.\d+$/.test(version))return {status:'not_configured'};
  try{
    const response=await fetchImpl(`https://graph.facebook.com/${version}/${id}?fields=id,display_phone_number`,{
      method:'GET',headers:{Authorization:`Bearer ${token}`},redirect:'error',signal:AbortSignal.timeout(8000)
    });
    if(!response.ok){
      await response.body?.cancel();
      return {status:response.status===429?'rate_limited':[400,401,403,404].includes(response.status)?'rejected':'unavailable'};
    }
    const result=await response.json();
    if(result.id!==id)return {status:'unavailable'};
    const raw=typeof result.display_phone_number==='string'?result.display_phone_number:'';
    const number=/^[+0-9 ()-]{1,35}$/.test(raw)?raw.replace(/[ ()-]/g,''):'';
    const senderNumber=number.startsWith('+')?number:'+'+number;
    return /^\+[1-9]\d{7,14}$/.test(senderNumber)?
      {status:'verified',senderNumber}:{status:'verified'};
  }catch{return {status:'unavailable'};}
}
