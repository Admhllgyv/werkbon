// Fixed and Easter-relative dates shown in the BE/NL staff calendar.
const fixed = new Set(['01-01','05-01','05-05','07-21','08-15','11-01','11-11','12-25','12-26']);
const easterOffsets = new Set([-2,0,1,39,49,50]);

export function publicHoliday(day) {
  const date=new Date(day+'T00:00:00Z');
  const year=date.getUTCFullYear(),mmdd=day.slice(5);
  if(fixed.has(mmdd))return true;
  const shiftedKingDay=new Date(Date.UTC(year,3,27)).getUTCDay()===0;
  if(mmdd===(shiftedKingDay?'04-26':'04-27'))return true;
  // Gregorian computus.
  const a=year%19,b=Math.floor(year/100),c=year%100,d=Math.floor(b/4),e=b%4;
  const f=Math.floor((b+8)/25),g=Math.floor((b-f+1)/3),h=(19*a+b-d-g+15)%30;
  const i=Math.floor(c/4),k=c%4,l=(32+2*e+2*i-h-k)%7,m=Math.floor((a+11*h+22*l)/451);
  const result=h+l-7*m+114;
  const easter=Date.UTC(year,Math.floor(result/31)-1,result%31+1);
  return easterOffsets.has((date-easter)/86_400_000);
}
