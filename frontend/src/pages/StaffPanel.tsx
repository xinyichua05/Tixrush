import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ScanLine, Trash2, UserPlus } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { toast } from 'sonner'
import { addStaff, listStaff, removeStaff } from '../api/gate'
import { ErrorMessage, Skeleton } from '../components/ui'

/**
 * Admin: who works the gates. Any existing account can be made gate staff (and back).
 * They see the new "Gate" page after their next login (the role travels in the login token).
 */
export function StaffPanel() {
  const queryClient = useQueryClient()
  const staff = useQuery({ queryKey: ['staff'], queryFn: listStaff })
  const [email, setEmail] = useState('')
  const [busy, setBusy] = useState(false)
  const refresh = () => queryClient.invalidateQueries({ queryKey: ['staff'] })

  async function add(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    try {
      const member = await addStaff(email.trim())
      toast.success(`${member.email} can now scan at the gates (after they log in again)`)
      setEmail('')
      await refresh()
    } catch (err) {
      toast.error(err instanceof Error ? err.message : 'Could not add')
    } finally {
      setBusy(false)
    }
  }

  async function remove(id: number, who: string) {
    try {
      await removeStaff(id)
      toast.success(`${who} is no longer gate staff`)
      await refresh()
    } catch (err) {
      toast.error(err instanceof Error ? err.message : 'Could not remove')
    }
  }

  return (
    <section className="panel glass">
      <div>
        <h2><ScanLine size={18} /> Gate staff</h2>
        <p className="muted small">Gate staff can open the Gate page and scan tickets at the door. Nothing else.</p>
      </div>
      <form className="staff-add" onSubmit={add}>
        <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} placeholder="Their account email" aria-label="Email" required />
        <button type="submit" className="btn btn-primary" disabled={busy}>
          <UserPlus size={16} /> Make gate staff
        </button>
      </form>
      <ErrorMessage error={staff.error} />
      {staff.isPending ? (
        <Skeleton height={48} />
      ) : staff.data?.length === 0 ? (
        <p className="muted small">No gate staff yet.</p>
      ) : (
        <ul className="staff-list">
          {staff.data?.map((m) => (
            <li key={m.id}>
              <span>{m.email}</span>
              <button type="button" className="icon-btn danger" onClick={() => remove(m.id, m.email)} aria-label={`Remove ${m.email}`}>
                <Trash2 size={16} />
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
