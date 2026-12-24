import { defineConfig } from 'cf/config'

export default defineConfig({
  worker: {
    name: 'sprigs-website',
    compatibilityDate: '2026-12-01',
    workersDev: false,
    previewUrls: false,
    assets: { htmlHandling: 'auto-trailing-slash' }
  }
})
