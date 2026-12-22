export type Role = 'PATIENT' | 'DOCTOR' | 'NURSE' | 'ADMIN'
export type Me = { subject: string; username: string; roles: Role[] }
export type Doctor = { id: string; name: string; specialty: string; fee: number }
export type Slot = { id: string; doctorId: string; startAt: string; endAt: string }
export type Appointment = {
  id: string
  doctorId: string
  doctorName: string
  patientId: string
  patientName: string
  startAt: string
  endAt: string
  status: 'PENDING_PAYMENT' | 'CONFIRMED' | 'COMPLETED' | 'CANCELLED' | 'EXPIRED'
  expiresAt: string
}
export type Invoice = {
  appointmentId: string
  fee: number
  amount: number
  discountPercent: number
  insuranceType: 'BHYT' | 'BHTN' | null
  status: string
  createdAt: string
}
export type Notification = { id: number; message: string; createdAt: string }
export type Profile = { patientId: string; fullName: string; dateOfBirth: string | null; phone: string | null; history: string | null }
export type Chart = {
  records: { id: string; diagnosis: string; notes: string | null; results: string | null; createdAt: string }[]
  vitals: { appointmentId: string; data: string; recordedAt: string }[]
}
export type Drug = { id: string; name: string; unit: string; stock: number }
export type Prescription = {
  id: string
  appointmentId: string
  patientId: string
  status: 'DRAFT' | 'ISSUED' | 'DISPENSED'
  createdAt: string
  items: { drugId: string; name: string; unit: string; quantity: number; dosage: string }[]
}
export type LogEntry = { id: number; actor: string; actorRoles: string; patientId: string; action: string; allowed: boolean; ip: string; at: string }
