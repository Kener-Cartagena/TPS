import { useMutation, useQuery } from '@tanstack/react-query'
import { api, unwrap } from '@/shared/api/client'

export function useMe() {
  return useQuery({
    queryKey: ['users', 'me'],
    queryFn: () => unwrap(api.GET('/api/v1/users/me')),
  })
}

export function useChangePassword() {
  return useMutation({
    mutationFn: (change: { currentPassword: string; newPassword: string }) =>
      unwrap(api.PUT('/api/v1/users/me/password', { body: change })),
  })
}
