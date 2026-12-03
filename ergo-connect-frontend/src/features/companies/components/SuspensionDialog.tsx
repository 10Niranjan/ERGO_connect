import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, TextField } from '@mui/material'
import type { FormEvent } from 'react'
import { problemMessage } from '../../../shared/problem'
import { useSuspendCompanyMutation, type Company } from '../companiesApi'

/**
 * ERGO Management suspends an approved company or lifts the suspension, always with a reason (client question 18). The
 * reason is kept in the audit trail and shown only inside ERGO.
 */
export function SuspensionDialog({ company, lift, onClose }: { company: Company; lift: boolean; onClose: () => void }) {
  const [suspend, { isLoading, error }] = useSuspendCompanyMutation()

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
              ? 'New RFQs, quotations and orders can start with it again.'
              : 'Its users can still sign in and what is already running goes on, but no new RFQs, quotations, orders or users can start with it.'}
          </DialogContentText>
          <TextField name="reason" label="Reason" required multiline minRows={3} autoFocus slotProps={{ htmlInput: { maxLength: 1000 } }} />
          {error && <Alert severity="error">{problemMessage(error)}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" color={lift ? 'primary' : 'error'} loading={isLoading}>
            {lift ? 'Lift suspension' : 'Suspend'}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}
