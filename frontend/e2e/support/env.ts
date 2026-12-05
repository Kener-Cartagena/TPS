/** Where the tests run and who they sign in as. The defaults suit docker-compose.yml. */
export const API_URL = process.env.TPS_API_URL ?? 'http://localhost:8080'
export const DASHBOARD_URL = 'http://localhost:4173'

export interface Credentials {
  username: string
  password: string
}

export const ADMIN: Credentials = {
  username: process.env.ADMIN_USERNAME ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'admin-local-password',
}

export const OPERATOR: Credentials = {
  username: process.env.OPERATOR_USERNAME ?? 'operator.demo',
  password: process.env.OPERATOR_PASSWORD ?? 'operator-demo-password',
}

export const AUDITOR: Credentials = {
  username: process.env.AUDITOR_USERNAME ?? 'auditor.demo',
  password: process.env.AUDITOR_PASSWORD ?? 'auditor-demo-password',
}

/** Set to write the README screenshots to docs/images while the flows run. */
export const SCREENSHOTS = Boolean(process.env.SCREENSHOTS)
