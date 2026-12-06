// An explicit list of test recipients is not a substitute for individual employee consent.
const PHONE=/^\+[1-9]\d{7,14}$/;
export function pilotPhones(config) {
  const raw=config.whatsappPilotPhones || config.whatsappPilotPhone || '';
  if(typeof raw!=='string')return [];
  const phones=raw.split(',').map(p=>p.trim());
  if(phones.length>5||phones.some(p=>!PHONE.test(p))||new Set(phones).size!==phones.length)return [];
  return phones;
}
export function pilotPhoneAllowed(config,phone) {
  return typeof phone==='string'&&pilotPhones(config).includes(phone);
}
