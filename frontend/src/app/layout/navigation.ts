import {
  IconArrowsExchange,
  IconBuildingBank,
  IconCash,
  IconHome,
  IconListDetails,
  IconUser,
  IconUsers,
  type Icon,
} from '@tabler/icons-react'
import type { Permission } from '@/shared/auth/permissions'

export interface NavItem {
  label: string
  to: string
  icon: Icon
  /** Shown to users with any of these; to everyone without. */
  anyOf?: Permission[]
}

export const NAVIGATION: NavItem[] = [
  { label: 'Home', to: '/', icon: IconHome },
  { label: 'Holders', to: '/holders', icon: IconUsers, anyOf: ['ACCOUNT_READ'] },
  { label: 'Accounts', to: '/accounts', icon: IconBuildingBank, anyOf: ['ACCOUNT_READ'] },
  {
    label: 'Operations',
    to: '/operations',
    icon: IconArrowsExchange,
    anyOf: ['TRANSFER_EXECUTE', 'DEPOSIT_EXECUTE', 'WITHDRAWAL_EXECUTE'],
  },
  {
    label: 'Transactions',
    to: '/transactions',
    icon: IconListDetails,
    anyOf: ['TRANSACTION_READ'],
  },
  { label: 'Payments', to: '/payments', icon: IconCash, anyOf: ['TRANSACTION_READ'] },
  { label: 'My profile', to: '/profile', icon: IconUser },
]
