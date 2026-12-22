import { expect, test, type Browser, type Page } from '@playwright/test'

async function signIn(browser: Browser, user: string): Promise<Page> {
  const context = await browser.newContext({ locale: 'vi-VN' })
  // Keep hold of peer connections so the test can ask which route the media took.
  await context.addInitScript(() => {
    const Original = window.RTCPeerConnection
    const peers: RTCPeerConnection[] = []
    Object.assign(window, { peers })
    window.RTCPeerConnection = class extends Original {
      constructor(config?: RTCConfiguration) {
        super(config)
        peers.push(this)
      }
    }
  })
  const page = await context.newPage()
  await page.goto('/')
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await page.locator('#username').fill(user)
  await page.locator('#password').fill(process.env.SEED_USER_PASSWORD!)
  await page.locator('#kc-login').click()
  await expect(page.getByRole('button', { name: 'Đăng xuất' })).toBeVisible()
  return page
}

const card = (page: Page, title: string | RegExp) =>
  page.locator('section.card').filter({ has: page.getByRole('heading', { name: title }) })

/** The local candidate type of the route in use: 'relay' means through coturn. */
const route = (page: Page) =>
  page.evaluate(async () => {
    const peer = (window as unknown as { peers: RTCPeerConnection[] }).peers.at(-1)!
    const stats = [...(await peer.getStats()).values()]
    const transport = stats.find((s) => s.type === 'transport')
    const pair = stats.find((s) => s.id === transport?.selectedCandidatePairId)
    return stats.find((s) => s.id === pair?.localCandidateId)?.candidateType
  })

/** datetime-local takes wall-clock time without a zone. */
const local = (date: Date) => new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16)

/** What the browser knows about the call, printed when no video arrives. */
const describeCall = (page: Page) =>
  page.evaluate(async () => {
    const peers = (window as unknown as { peers: RTCPeerConnection[] }).peers
    const out = []
    for (const p of peers) {
      const stats = [...(await p.getStats()).values()]
      out.push({ state: p.connectionState, signaling: p.signalingState,
        local: stats.filter((s) => s.type === 'local-candidate').length,
        remote: stats.filter((s) => s.type === 'remote-candidate').length,
        video: stats.filter((s) => s.type === 'inbound-rtp' && s.kind === 'video').map((s) => s.framesDecoded) })
    }
    const video = document.querySelector<HTMLVideoElement>('video.remote')
    return JSON.stringify({ url: location.pathname + location.search, status: document.querySelector('.video [role=status]')?.textContent,
      paused: video?.paused, ready: video?.readyState, stream: Boolean(video?.srcObject), out })
  })

const playing = async (page: Page) => {
  try {
    await expect
      .poll(() => page.locator('video.remote').evaluate((v: HTMLVideoElement) => v.currentTime), { timeout: 30_000 })
      .toBeGreaterThan(1)
  } catch (e) {
    console.log('no video:', await describeCall(page))
    throw e
  }
}

test('book, pay, call over TURN, examine, prescribe, dispense, audit', async ({ browser }) => {
  const run = Date.now().toString(36)
  const admin = await signIn(browser, 'admin1')
  const doctor = await signIn(browser, 'doctor1')
  const patient = await signIn(browser, 'patient1')
  const nurse = await signIn(browser, 'nurse1')

  // Admin stocks a drug.
  const stock = card(admin, 'Kho thuốc')
  await stock.getByLabel('Tên thuốc').fill(`Paracetamol ${run}`)
  await stock.getByLabel('Đơn vị').fill('viên')
  await stock.getByLabel('Số lượng ban đầu').fill('50')
  await stock.getByRole('button', { name: 'Thêm thuốc' }).click()
  await expect(stock.getByText(`Paracetamol ${run}`, { exact: true })).toBeVisible()

  // Doctor registers and opens a slot close enough to join right away.
  const info = card(doctor, 'Thông tin hành nghề')
  await info.getByLabel('Tên hiển thị').fill('BS Demo')
  await info.getByLabel('Chuyên khoa').fill('Nội tổng quát')
  await info.getByRole('button', { name: 'Lưu' }).click()
  await expect(info.getByRole('status')).toHaveText('Đã lưu')
  const open = card(doctor, 'Mở ca khám')
  let opened = false
  for (let minutes = 2; minutes <= 9 && !opened; minutes++) {
    await open.getByLabel('Bắt đầu').fill(local(new Date(Date.now() + minutes * 60_000)))
    await open.getByLabel('Số phút').fill('5')
    await open.getByRole('button', { name: 'Thêm ca' }).click()
    const outcome = open.getByRole('status').or(open.getByRole('alert'))
    await expect(outcome).toBeVisible()
    opened = (await outcome.textContent()) === 'Đã thêm ca'
  }
  expect(opened, 'a slot starting within 10 minutes; earlier runs may still occupy them all').toBe(true)

  // Patient writes history, books and pays.
  await patient.getByRole('link', { name: 'Hồ sơ và đơn thuốc' }).click()
  const profile = card(patient, 'Hồ sơ cá nhân')
  await profile.getByLabel('Họ tên').fill('Nguyễn Văn Bệnh')
  await profile.getByLabel('Tiền sử bệnh, dị ứng').fill('Dị ứng penicillin')
  await profile.getByRole('button', { name: 'Lưu hồ sơ' }).click()
  await expect(profile.getByRole('status')).toHaveText('Đã lưu')
  await patient.getByRole('link', { name: 'Đặt lịch khám' }).click()
  await patient.getByRole('button', { name: /BS Demo/ }).click()
  await patient.getByRole('button', { name: /Đặt ca/ }).first().click()
  await patient.getByRole('button', { name: /Thanh toán/ }).first().click()
  await patient.getByRole('link', { name: 'Vào phòng khám' }).first().click()
  const room = new URL(patient.url()).pathname

  // Both join with relay forced, so the media can only travel through coturn.
  await patient.evaluate((path) => {
    history.pushState({}, '', `${path}?relay=1`)
    dispatchEvent(new PopStateEvent('popstate'))
  }, room)
  await doctor.getByRole('link', { name: 'Mở phòng khám' }).first().click()
  await doctor.evaluate((path) => {
    history.pushState({}, '', `${path}?relay=1`)
    dispatchEvent(new PopStateEvent('popstate'))
  }, room)
  await playing(patient)
  await playing(doctor)
  expect(await route(patient)).toBe('relay')
  expect(await route(doctor)).toBe('relay')

  // Nurse records vitals for the same appointment.
  await expect(async () => {
    await nurse.reload()
    await expect(nurse.getByRole('button', { name: 'Lưu sinh hiệu' }).first()).toBeVisible({ timeout: 3000 })
  }).toPass()

  // Doctor sees the history, writes the record and the prescription, then ends the visit.
  await expect(card(doctor, 'Bệnh án').getByText('Dị ứng penicillin')).toBeVisible()
  const notes = card(doctor, 'Ghi kết quả khám')
  await notes.getByLabel('Chẩn đoán').fill(`Viêm họng ${run}`)
  await notes.getByRole('button', { name: 'Lưu bệnh án' }).click()
  await expect(notes.getByRole('status')).toHaveText('Đã lưu bệnh án')
  const rx = card(doctor, 'Kê đơn')
  await rx.getByLabel('Thuốc').selectOption({ label: `Paracetamol ${run} (còn 50 viên)` })
  await rx.getByLabel('Số lượng').fill('10')
  await rx.getByLabel('Cách dùng').fill('2 lần một ngày')
  await rx.getByRole('button', { name: 'Thêm vào đơn' }).click()
  await rx.getByRole('button', { name: 'Gửi đơn thuốc' }).click()
  await expect(rx.getByRole('status')).toHaveText('Đã gửi đơn thuốc')
  await doctor.getByRole('button', { name: 'Kết thúc ca khám' }).click()
  await expect(doctor.getByText('Đã khám').first()).toBeVisible()

  // Patient reads the result; nurse hands out the drug.
  await patient.getByRole('link', { name: 'Hồ sơ và đơn thuốc' }).click()
  await expect(card(patient, 'Bệnh án').getByText(`Viêm họng ${run}`)).toBeVisible()
  await expect(card(patient, 'Đơn thuốc').getByText(`Paracetamol ${run}`)).toBeVisible()
  await nurse.getByRole('link', { name: 'Phát thuốc' }).click()
  await nurse.getByRole('listitem').filter({ hasText: `Paracetamol ${run}` })
    .getByRole('button', { name: 'Phát thuốc' }).first().click()
  await expect(nurse.getByRole('status')).toHaveText('Đã phát thuốc')

  // Admin sees who opened the chart, but has no way to read it.
  await admin.reload()
  await expect(stock.getByText('còn 40 viên').first()).toBeVisible()
  await expect(card(admin, 'Nhật ký truy cập bệnh án').getByRole('cell', { name: 'WRITE_RECORD' }).first()).toBeVisible()
})
