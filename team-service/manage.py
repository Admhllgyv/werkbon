"""Local administrator commands. No password is accepted through command-line arguments."""
from pathlib import Path
import argparse, getpass, hashlib, json, os, shutil, sqlite3, stat, tempfile, zipfile
from db import Config, Database
from reminders import tick


def backup(config,output):
    if not config.db_path.is_file(): raise ValueError('Veritabanı bulunamadı.')
    output=Path(output).resolve()
    if output.exists(): raise ValueError('Yedek dosyası zaten var; yeni bir dosya adı seçin.')
    output.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory() as work:
        work=Path(work); snap=work/'adm.sqlite3'
        with sqlite3.connect(config.db_path) as source,sqlite3.connect(snap) as dest:source.backup(dest)
        with sqlite3.connect(snap) as check:
            if check.execute('PRAGMA integrity_check').fetchone()[0]!='ok':raise ValueError('Veritabanı doğrulanamadı.')
            images=[(r[0],r[1]) for r in check.execute('SELECT id,filename FROM receipts')]
        entries={'adm.sqlite3':snap}
        for rid,name in images:
            image=config.receipts_dir/name
            if not image.is_file():raise ValueError('Fiş fotoğrafı eksik: '+rid)
            entries['receipts/'+name]=image
            original=config.receipts_dir/(rid+'.original')
            if original.is_file():entries['receipts/'+original.name]=original
        manifest={'format':'adm-team-backup-1','files':{name:hashlib.sha256(p.read_bytes()).hexdigest() for name,p in entries.items()}}
        temp=output.with_suffix(output.suffix+'.tmp')
        try:
            with zipfile.ZipFile(temp,'w',zipfile.ZIP_DEFLATED) as z:
                for name,p in entries.items():z.write(p,name)
                z.writestr('manifest.json',json.dumps(manifest,ensure_ascii=False))
            os.chmod(temp,0o600);temp.replace(output)
        finally:temp.unlink(missing_ok=True)
    return len(entries)


def inspect_backup(archive):
    with zipfile.ZipFile(archive) as z:
        infos=z.infolist()
        if len(infos)>100000 or sum(i.file_size for i in infos)>4_000_000_000:raise ValueError('Yedek boyutu sınırı aşıldı.')
        if any(stat.S_ISLNK(i.external_attr >> 16) or i.file_size > 512_000_000 for i in infos):raise ValueError('Yedekte desteklenmeyen dosya var.')
        names=[i.filename for i in infos]
        if len(names)!=len(set(names)):raise ValueError('Yedekte tekrarlanan dosya adı var.')
        manifest=json.loads(z.read('manifest.json'))
        if manifest.get('format')!='adm-team-backup-1' or set(names)!=(set(manifest.get('files',{}))|{'manifest.json'}):raise ValueError('Yedek manifesti geçersiz.')
        for name,digest in manifest['files'].items():
            if name!='adm.sqlite3' and not (name.startswith('receipts/') and '/' not in name[9:] and '..' not in name and '\\' not in name):raise ValueError('Yedekte güvensiz dosya yolu var.')
            if hashlib.sha256(z.read(name)).hexdigest()!=digest:raise ValueError('Yedek bütünlüğü doğrulanamadı.')
        if 'adm.sqlite3' not in names:raise ValueError('Yedekte veritabanı yok.')
        return manifest


def main():
    parser=argparse.ArgumentParser(description='ADM TECHNICS Ekip yönetimi')
    sub=parser.add_subparsers(dest='command',required=True)
    p=sub.add_parser('bootstrap');p.add_argument('--username',required=True);p.add_argument('--name',required=True)
    p=sub.add_parser('backup');p.add_argument('--output',required=True)
    p=sub.add_parser('verify-backup');p.add_argument('--input',required=True)
    sub.add_parser('reminder-tick')
    args=parser.parse_args();cfg=Config.from_env()
    if args.command=='bootstrap':
        password=getpass.getpass('Yönetici şifresi (en az 12 karakter): ')
        if password!=getpass.getpass('Şifreyi tekrar girin: '):raise ValueError('Şifreler aynı değil.')
        Database(cfg).create_admin(args.username,args.name,password)
        print('Yönetici oluşturuldu. Şifre kayda yazılmadı; veritabanında yalnızca güvenli özeti saklanır.')
    elif args.command=='backup':
        print('Doğrulanmış yedek oluşturuldu; dosya sayısı:',backup(cfg,args.output))
    elif args.command=='verify-backup':
        print('Yedek bütünlüğü doğrulandı; dosya sayısı:',len(inspect_backup(args.input)['files']))
    elif args.command=='reminder-tick':
        tick(Database(cfg));print('Hatırlatma denetimi tamamlandı. Canlı gönderim yalnızca etkin sağlayıcı ve çalışan tercihiyle yapılır.')

if __name__=='__main__':main()
