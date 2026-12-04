import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, TextField } from '@mui/material'
import type { FormEvent } from 'react'
import { problemMessage } from '../../../shared/problem'
import { useSuspendCompanyMutation, useSuspensionImpactQuery, type Company, type SuspensionImpact } from '../companiesApi'

/** What the backend says a suspension would stop now, as one sentence. */
function impactText(impact: SuspensionImpact): string {
  const parts: [number, string, string][] = [
    [impact.rfqsCancelled, 'RFQ cancelled', 'RFQs cancelled'],
    [impact.rfqsEndedApproved, 'RFQ closed as approved (its undecided parts stop)', 'RFQs closed as approved (their undecided parts stop)'],
    [impact.quotationsWithdrawn, 'quotation waiting for the customer withdrawn', 'quotations waiting for the customer withdrawn'],
    [impact.supplierQuotesTakenBack, 'supplier quote taken back', 'supplier quotes taken back'],
  ]
  const said = parts.filter(([n]) => n > 0).map(([n, one, many]) => `${n} ${n === 1 ? one : many}`)
  return said.length === 0 ? 'No RFQ or quotation is running with it.' : `If suspended now: ${said.join('; ')}.`
}

/**
 * ERGO Management suspends an approved company or lifts the suspension, always with a reason (client question 18). The
 * reason is kept in the audit trail and shown only inside ERGO. Before suspending, it shows what would stop (slice 6).
 */
export function SuspensionDialog({ company, lift, onClose }: { company: Company; lift: boolean; onClose: () => void }) {
  const [suspend, { isLoading, error }] = useSuspendCompanyMutation()
  const impact = useSuspensionImpactQuery(company.id, { skip: lift })

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const reason = String(new FormData(event.currentTarget).get('reason') ?? '')
    try {
      await suspend({ id: company.id, lift, reason }).unwrap()
      onClose()
    } catch {
      // shown below
    }
  }

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <form onSubmit={handleSubmit}>
        <DialogTitle>
          {lift ? 'Lift the suspension of' : 'Suspend'} {company.profile.name}
        </DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          <DialogContentText>
            {lift
              ? 'New RFQs, quotations and orders can start with it again. RFQs and quotations the suspension ended stay as they are.'
              : 'Its users can still sign in and orders already running go on, but no new RFQs, quotations, orders or users can start with it.'}
          </DialogContentText>
          {!lift && impact.data && (
            <Alert severity="warning">
              {impactText(impact.data)} This cannot be undone: lifting the suspension later does not bring them back.
            </Alert>
          )}
          {!lift && impact.error && <Alert severity="error">{problemMessage(impact.error)}</Alert>}
          <TextField name="reason" label="Reason" required multiline minRows={3} autoFocus slotProps={{ htmlInput: { maxLength: 1000 } }} />
          {error && <Alert severity="error">{problemMessage(error)}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button
            type="submit"
            variant="contained"
            color={lift ? 'primary' : 'error'}
            loading={isLoading}
            disabled={!lift && !impact.data}
          >
            {lift ? 'Lift suspension' : 'Suspend'}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}
