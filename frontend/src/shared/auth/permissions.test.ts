import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { Role } from '@/shared/api/types'
import { hasPermission, PERMISSIONS, ROLE_PERMISSIONS } from './permissions'

// Tests run from frontend/ (npm test), next to backend/ in the repository.
const ROLE_JAVA = resolve(
  process.cwd(),
  '../backend/src/main/java/io/github/kenercartagena/tps/identity/domain/Role.java',
)

/** The permissions of each role in the backend's Role.java: `ROLE(Set.of(Permissions.X, ...))`. */
function backendRoles(): Record<string, string[]> {
  const source = readFileSync(ROLE_JAVA, 'utf8')
  const roles: Record<string, string[]> = {}
  for (const match of source.matchAll(/^\s*([A-Z_]+)\(Set\.of\(([^;]*?)\)\)/gms)) {
    const [, role = '', list = ''] = match
    roles[role] = [...list.matchAll(/Permissions\.([A-Z_]+)/g)].map(([, name]) => name ?? '')
  }
  return roles
}

describe('permissions', () => {
  it('match the backend role by role, so the dashboard never shows what the API refuses', () => {
    const backend = backendRoles()
    expect(Object.keys(backend).sort()).toEqual(Object.keys(ROLE_PERMISSIONS).sort())
    for (const [role, permissions] of Object.entries(ROLE_PERMISSIONS)) {
      expect({ role, permissions: [...permissions].sort() }).toEqual({
        role,
        permissions: [...(backend[role] ?? [])].sort(),
      })
    }
  })

  it('name only permissions that exist', () => {
    const all = new Set<string>(PERMISSIONS)
    for (const permissions of Object.values(ROLE_PERMISSIONS)) {
      permissions.forEach((permission) => expect(all.has(permission)).toBe(true))
    }
  })

  it('keep money away from administrators and auditors', () => {
    const roles: Role[] = ['SYSTEM_ADMIN', 'AUDITOR']
    for (const role of roles) {
      expect(hasPermission(role, 'TRANSFER_EXECUTE')).toBe(false)
    }
    expect(hasPermission('OPERATOR', 'TRANSFER_EXECUTE')).toBe(true)
    expect(hasPermission(undefined, 'ACCOUNT_READ')).toBe(false)
  })
})
