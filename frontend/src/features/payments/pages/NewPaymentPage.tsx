import { Card, SimpleGrid } from '@mantine/core'
import { useNavigate } from 'react-router'
import { notifySuccess } from '@/shared/ui/notify'
import { PageHeader } from '@/shared/ui/PageHeader'
import { PaymentForm } from '../components/PaymentForm'
import { SimulatorScenarios } from '../components/SimulatorScenarios'

export function NewPaymentPage() {
  const navigate = useNavigate()
  return (
    <>
      <PageHeader
        title="New payment"
        description="The amount is held on the account until the provider confirms the payment."
      />
      <SimpleGrid cols={{ base: 1, lg: 2 }}>
        <Card withBorder>
          <PaymentForm
            onDone={(payment) => {
              notifySuccess(
                payment.status === 'COMPLETED'
                  ? 'Payment completed'
                  : 'Payment sent to the provider',
              )
              void navigate(`/payments/${payment.id}`)
            }}
          />
        </Card>
        <Card withBorder>
          <SimulatorScenarios />
        </Card>
      </SimpleGrid>
    </>
  )
}
