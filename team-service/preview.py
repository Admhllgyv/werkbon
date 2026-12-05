"""Local preview only. Production uses the container command in Dockerfile."""
import os, argparse
from pathlib import Path
import uvicorn
from app import create_app
from db import Config
if __name__ == '__main__':
    args = argparse.ArgumentParser()
    args.add_argument('--host', default='127.0.0.1')
    args.add_argument('--port', type=int, default=int(os.environ.get('PORT','3000')))
    options, _ = args.parse_known_args()
    data = Path(os.environ.get('ADM_PREVIEW_DATA_DIR', str(Path(__file__).parent / '.preview-data')))
    application = create_app(Config(data_dir=data, secure_cookies=False, scheduler_enabled=False))
    uvicorn.run(application, host=options.host, port=options.port, proxy_headers=True)
