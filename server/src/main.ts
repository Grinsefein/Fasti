import { createApp } from './app.ts';
import { config } from './config.ts';
import { SERVICE_NAME, VERSION } from './constants.ts';

try {
  const { app } = await createApp();
  app.listen(config.port, config.host, () => {
    console.log(
      `ChronoSelf Server v${VERSION} (${SERVICE_NAME}, Blueprint Normalized) listening on port ${config.port}`,
    );
  });
} catch (err) {
  console.error('Failed to start ChronoSelf Server:', err);
  process.exit(1);
}
