import { Button } from '@mui/material'
import { useState } from 'react'
import { TemporaryPasswordDialog } from '../../admin/components/TemporaryPasswordDialog'
import { UserDialog } from '../../admin/components/UserDialog'
import { useSendCompanyForApprovalMutation, useSetCompanyActiveMutation, type Company, type ReviewDecision } from '../companiesApi'
import { AssessmentsDialog } from './AssessmentsDialog'
import { CompanyDialog } from './CompanyDialog'
import { ReviewDialog } from './ReviewDialog'
import { SuspensionDialog } from './SuspensionDialog'
import { useConfirm } from '@/components/ui/useConfirm'

interface Props {
  company: Company
  onError: (error: unknown) => void
}

/**
 * The buttons of one company row, and the dialogs they open. Which buttons appear is decided by the backend
 * ({@code company.actions}), the same checks that enforce them. Shared by the Customers & suppliers page and the
 * Suppliers page, so both offer exactly the same actions.
 */
export function CompanyRowActions({ company, onError }: Props) {
  const [sendForApproval] = useSendCompanyForApprovalMutation()
  const [setActive] = useSetCompanyActiveMutation()
  const [editing, setEditing] = useState(false)
  const [addingUser, setAddingUser] = useState(false)
  const [assessing, setAssessing] = useState(false)
  const [reviewing, setReviewing] = useState<ReviewDecision | null>(null)
  const [suspending, setSuspending] = useState<'suspend' | 'lift' | null>(null)
  const [issued, setIssued] = useState<{ email: string; password: string } | null>(null)
  const [confirm, confirmDialog] = useConfirm()
  const can = (action: Company['actions'][number]) => company.actions.includes(action)

  async function run(action: () => Promise<unknown>, question?: string) {
    if (question && !(await confirm(question))) return
    onError(null)
    await action().catch(onError)
  }

  return (
    <>
      {can('APPROVE') && (
        <Button size="small" onClick={() => setReviewing('approve')}>
          Approve
        </Button>
      )}
      {can('REQUEST_INFO') && (
        <Button size="small" onClick={() => setReviewing('request-info')}>
          Ask for info
        </Button>
      )}
      {can('REJECT') && (
        <Button size="small" color="error" onClick={() => setReviewing('reject')}>
          Reject
        </Button>
      )}
      {can('EDIT') && (
        <Button size="small" onClick={() => setEditing(true)}>
          Edit
        </Button>
      )}
      {can('VIEW_ASSESSMENTS') && (
        <Button size="small" onClick={() => setAssessing(true)}>
          {company.type === 'SUPPLIER' ? 'Audit reports' : 'Assessments'}
        </Button>
      )}
      {can('ADD_USER') && (
        <Button size="small" onClick={() => setAddingUser(true)}>
          Add user
        </Button>
      )}
      {can('SEND_FOR_APPROVAL') && (
        <Button
          size="small"
          variant="outlined"
          onClick={() => void run(() => sendForApproval(company.id).unwrap(), `Send ${company.profile.name} to ERGO Management for approval?`)}
        >
          Send for approval
        </Button>
      )}
      {can('SUSPEND') && (
        <Button size="small" color="error" onClick={() => setSuspending('suspend')}>
          Suspend
        </Button>
      )}
      {can('LIFT_SUSPENSION') && (
        <Button size="small" onClick={() => setSuspending('lift')}>
          Lift suspension
        </Button>
      )}
      {can('DEACTIVATE') && (
        <Button
          size="small"
          color="error"
          onClick={() =>
            void run(
              () => setActive({ id: company.id, active: false }).unwrap(),
              `Deactivate ${company.profile.name}? Its users will no longer be able to sign in.`,
            )
          }
        >
          Deactivate
        </Button>
      )}
      {can('ACTIVATE') && (
        <Button size="small" onClick={() => void run(() => setActive({ id: company.id, active: true }).unwrap())}>
          Activate
        </Button>
      )}
      {assessing && <AssessmentsDialog company={company} onClose={() => setAssessing(false)} />}
      {editing && <CompanyDialog company={company} onClose={() => setEditing(false)} />}
      {suspending && <SuspensionDialog company={company} lift={suspending === 'lift'} onClose={() => setSuspending(null)} />}
      {reviewing && <ReviewDialog company={company} decision={reviewing} onClose={() => setReviewing(null)} />}
      {addingUser && (
        <UserDialog
          user={null}
          fixedCompanyId={company.id}
          onClose={() => setAddingUser(false)}
          onCreated={(email, password) => {
            setAddingUser(false)
            setIssued({ email, password })
          }}
        />
      )}
      {issued && <TemporaryPasswordDialog {...issued} onClose={() => setIssued(null)} />}
      {confirmDialog}
    </>
  )
}
