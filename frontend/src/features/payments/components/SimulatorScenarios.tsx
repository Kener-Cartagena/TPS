import { Code, Table, Text } from '@mantine/core'

/**
 * The provider is a simulator: how the beneficiary's account number ends decides what
 * it does (docs/payments.md#simulated-provider), so every path can be tried.
 */
const SCENARIOS: [string, string][] = [
  ['any other', 'Approves at once'],
  ['9001', 'Declines the payment'],
  ['9002', 'Answers "pending", approves when asked again'],
  ['9003', 'Approves, but answers too late (a timeout)'],
  ['9004', 'Fails twice, then approves'],
  ['9005', 'Refuses for good: the money is released'],
  ['9006', 'Never answers: retries run out, the money stays on hold'],
]

export function SimulatorScenarios() {
  return (
    <>
      <Text size="sm" mb="xs">
        The provider is simulated. How the beneficiary&apos;s account number ends decides what it
        does:
      </Text>
      <Table withRowBorders={false} verticalSpacing={4}>
        <Table.Tbody>
          {SCENARIOS.map(([suffix, behaviour]) => (
            <Table.Tr key={suffix}>
              <Table.Td w={110}>
                {suffix === 'any other' ? (
                  <Text size="sm" c="dimmed">
                    any other
                  </Text>
                ) : (
                  <Code>…{suffix}</Code>
                )}
              </Table.Td>
              <Table.Td>
                <Text size="sm">{behaviour}</Text>
              </Table.Td>
            </Table.Tr>
          ))}
        </Table.Tbody>
      </Table>
    </>
  )
}
