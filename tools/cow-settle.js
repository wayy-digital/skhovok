// Executes an order signed by the app the way a CoW solver would, on a local copy of Base (anvil on :8546).
const fs = require('fs'); const { ethers } = require('ethers')
const p = new ethers.JsonRpcProvider(process.env.BASE_FORK || 'http://127.0.0.1:8546', undefined, { batchMaxCount: 1 })
const SET = '0x9008D19f58AAbD9eD0D60971565AA8510560ab41', USDC = '0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913', REL = '0xC92E8bdf79f0507f65a392b0ab4667716BFE0110'
const erc = new ethers.Contract(USDC, ['function balanceOf(address) view returns(uint256)', 'function allowance(address,address) view returns(uint256)'], p)
const set = new ethers.Contract(SET, ['function authenticator() view returns(address)', 'function settle(address[] tokens,uint256[] prices,(uint256 sellTokenIndex,uint256 buyTokenIndex,address receiver,uint256 sellAmount,uint256 buyAmount,uint32 validTo,bytes32 appData,uint256 feeAmount,uint256 flags,uint256 executedAmount,bytes signature)[] trades,(address target,uint256 value,bytes callData)[][3] interactions)'], p)
const send = async (from, to, data) => { const h = await p.send('eth_sendTransaction', [{ from, to, data, gas: '0x2dc6c0' }]); return p.waitForTransaction(h) }
// Public nodes refuse to look up receipts that do not exist yet; those answers are harmless.
console.error = () => {}
;(async () => {
  const o = JSON.parse(fs.readFileSync(process.argv[2])); const me = o.from
  const slot = ethers.keccak256(ethers.AbiCoder.defaultAbiCoder().encode(['address', 'uint256'], [me, 9]))
  await p.send('anvil_setStorageAt', [USDC, slot, ethers.zeroPadValue(ethers.toBeHex(41268210n), 32)])
  console.log('before: USDC', await erc.balanceOf(me), 'ETH', await p.getBalance(me), 'nonce', await p.getTransactionCount(me))
  const auth = await set.authenticator(); const solver = '0x00000000000000000000000000000000000050e1'
  const a = new ethers.Contract(auth, ['function manager() view returns(address)', 'function addSolver(address)', 'function isSolver(address) view returns(bool)'], p); const boss = await a.manager()
  for (const x of [boss, solver, SET]) await p.send('anvil_setBalance', [x, '0x8ac7230489e80000']); for (const x of [boss, solver]) await p.send('anvil_impersonateAccount', [x])
  await send(boss, auth, a.interface.encodeFunctionData('addSolver', [solver])); console.log('solver', await a.isSolver(solver))
  const hooks = JSON.parse(o.appData).metadata.hooks.pre.map(h => [h.target, 0, h.callData])
  const trade = [0, 1, o.receiver, o.sellAmount, o.buyAmount, o.validTo, o.appDataHash, 0, 0, 0, o.signature]
  const go = (t, pre) => send(solver, SET, set.interface.encodeFunctionData('settle', [[USDC, o.buyToken], [o.buyAmount, o.sellAmount], [t], [pre, [], []]]))
  const greedy = [...trade]; greedy[4] = (BigInt(o.buyAmount) / 2n).toString()
  console.log('half the promised ETH ->', await go(greedy, hooks).then(r => r.status, () => 'reverted')); console.log('without the permit ->', await go(trade, []).then(r => r.status, () => 'reverted'))
  const r = await go(trade, hooks); console.log('settled ->', r.status, 'gas', r.gasUsed)
  console.log('after: USDC', await erc.balanceOf(me), 'ETH', await p.getBalance(me), 'promised', o.buyAmount, 'allowance left', await erc.allowance(me, REL), 'nonce', await p.getTransactionCount(me))
  console.log('again ->', await go(trade, []).then(r => r.status, () => 'reverted')); p.destroy()
})()
