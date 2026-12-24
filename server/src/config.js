import path from 'node:path';

const env = process.env;
export const config = {
  port: Number(env.PORT || 42070),
  dataDir: env.DATA_DIR || path.resolve('data'),
  setupCode: env.SETUP_CODE || '',
  keepBackups: Math.max(0, Number(env.KEEP_BACKUPS ?? 7) || 0),
  webDir: env.WEB_DIR || new URL('../web/', import.meta.url).pathname,
  sharedDir: env.SHARED_DIR || new URL('../../shared/', import.meta.url).pathname,
};
