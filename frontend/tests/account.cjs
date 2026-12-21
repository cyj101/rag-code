const { chromium } = require('playwright')
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')

const origin = process.env.E2E_ORIGIN || 'http://127.0.0.1:5173'
const dir = path.resolve(__dirname, '../../logs/ui-tests')
const file = path.join(dir, 'accounts.local.json')
const local = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : {}
const passed = []

async function main() {
  const browser = await chromium.launch({channel:process.env.E2E_BROWSER || 'msedge'})
  const page = await browser.newPage()
  page.setDefaultTimeout(90000)
  let original, token, changed = false
  try {
    await page.goto(origin + '/#account')
    await page.getByPlaceholder('请输入用户名').fill(process.env.E2E_USER || local.E2E_USER)
    await page.getByPlaceholder('请输入密码').fill(process.env.E2E_PASSWORD || local.E2E_PASSWORD)
    const quota = page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/users/usage'))
    await page.getByRole('button', {name:'登录工作台'}).click()
    const usage = (await (await quota).json()).data
    assert.equal(typeof usage.llm.usedTokens, 'number')
    assert.equal(typeof usage.embedding.usedTokens, 'number')
    await page.locator('.usage-metrics').waitFor()
    passed.push('真实 LLM 和 Embedding 用量及账户页')
    const select = page.locator('.org-select-wrap select')
    token = await page.evaluate(() => localStorage.getItem('rag_token'))
    original = await select.inputValue()
    const other = (await select.locator('option').evaluateAll(options => options.map(o => o.value))).find(t => t && t !== original)
    assert.ok(original && other, '需含有两个已分配组织的专用账号')
    for (const org of [other,original]) {
      const reread = page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/users/me'))
      changed = true
      await select.selectOption(org)
      assert.equal((await (await reread).json()).data.primaryOrg,org)
    }
    changed = false
    passed.push('从页面切换已分配组织并恢复原主组织')
    const packages = page.waitForResponse(r => new URL(r.url()).pathname.endsWith('/recharge/packages'))
    await page.getByLabel('明细类型').selectOption('packages')
    assert.ok(Array.isArray((await (await packages).json()).data))
    passed.push('从页面读取充值套餐')
  } finally {
    try {
      if (changed) {
        const restore = await page.request.put(origin+'/api/v1/users/primary-org', {headers:{Authorization:'Bearer '+token},data:{primaryOrg:original}})
        assert.equal((await restore.json()).code,200,'恢复专用账号主组织')
      }
    } finally { await browser.close() }
  }
}
main().catch(e=>{console.error(e.message.split('\n')[0]);process.exitCode=1}).finally(()=>{
  fs.mkdirSync(dir,{recursive:true})
  fs.writeFileSync(path.join(dir,'account.json'),JSON.stringify({passed,success:!process.exitCode},null,2))
  console.log(passed)
})
