import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {spawnSync} from 'node:child_process';

const root=path.dirname(path.dirname(fileURLToPath(import.meta.url)));
let count=0;
async function check(dir) {
  for (const item of await fs.readdir(dir,{withFileTypes:true})) {
    if (['node_modules','public','dist','backups','.git'].includes(item.name)) continue;
    const name=path.join(dir,item.name);
    if (item.isDirectory()) await check(name);
    else if (item.name.endsWith('.mjs')) {
      const result=spawnSync(process.execPath,['--check',name],{stdio:'inherit'});
      if (result.status!==0) process.exit(1);
      count++;
    }
  }
}
await check(root);
console.log(`${count} JavaScript dosyası söz dizimi kontrolünden geçti.`);
