"""Checks the wallet's keys, addresses and signatures with independent libraries.
FUZZ=/tmp/fuzz.json ./gradlew :app:testSiteDebugUnitTest --tests '*FuzzTest*'; pip install eth-account bip-utils solders python-bitcoinlib base58; python3 tools/check.py /tmp/fuzz.json"""
import json, sys, hashlib, struct
from eth_account import Account
from eth_account.messages import encode_defunct, encode_typed_data
from bip_utils import Bip39SeedGenerator, Bip44, Bip84, Bip44Coins, Bip84Coins, Bip44Changes, Bip32Slip10Ed25519, Bip39MnemonicValidator
from solders.transaction import Transaction as SolTx
from solders.pubkey import Pubkey
import base58, bitcoin
from bitcoin.core import CTransaction, CTxOut, b2lx
from bitcoin.core.script import SignatureHash, SIGHASH_ALL, SIGVERSION_WITNESS_V0, CScript, OP_DUP, OP_HASH160, OP_EQUALVERIFY, OP_CHECKSIG
from bitcoin.core.key import CPubKey
from bitcoin.wallet import CBitcoinAddress
from eth_keys import keys
bitcoin.SelectParams('mainnet'); Account.enable_unaudited_hdwallet_features(); N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141
def h160(b): return hashlib.new('ripemd160', hashlib.sha256(b).digest()).digest()
def proto(b):
    i, o = 0, {}
    def v():
        nonlocal i; x = s = 0
        while True:
            c = b[i]; i += 1; x |= (c & 127) << s; s += 7
            if c < 128: return x
    while i < len(b):
        t = v()
        if t & 7 == 0: o[t >> 3] = v()
        else: assert t & 7 == 2; n = v(); o[t >> 3] = b[i:i + n]; i += n
    return o
def low(sig): return int.from_bytes(sig[32:64], 'big') <= N // 2
all_ = json.load(open(sys.argv[1])); done = 0; seen = set()
for c in all_:
    assert Bip39MnemonicValidator().IsValid(c['words']); assert c['words'] not in seen; seen.add(c['words']); seed = Bip39SeedGenerator(c['words']).Generate()
    p = lambda k: Bip44.FromSeed(seed, k).Purpose().Coin().Account(0).Change(Bip44Changes.CHAIN_EXT).AddressIndex(0)
    assert p(Bip44Coins.ETHEREUM).PublicKey().ToAddress() == c['EVM'] == Account.from_mnemonic(c['words']).address; assert p(Bip44Coins.TRON).PublicKey().ToAddress() == c['TRON']
    b84 = Bip84.FromSeed(seed, Bip84Coins.BITCOIN).Purpose().Coin().Account(0).Change(Bip44Changes.CHAIN_EXT).AddressIndex(0); assert b84.PublicKey().ToAddress() == c['BTC']
    for path, k in (("m/44'/501'/0'/0'", 'SOL'), ("m/44'/501'/0'", 'trust')): assert base58.b58encode(Bip32Slip10Ed25519.FromSeed(seed).DerivePath(path).PublicKey().RawCompressed().ToBytes()[1:]).decode() == c[k]
    # Ethereum: the sender is recovered and every field compared
    t = c['tx']; key = Account.from_mnemonic(c['words']).key
    ref = Account.sign_transaction(dict(type=2, chainId=t['chainId'], nonce=t['nonce'], maxPriorityFeePerGas=int(t['tip']), maxFeePerGas=int(t['max']), gas=int(t['gas']), to=t['to'], value=int(t['value']), data=t['data']), key)
    assert Account.recover_transaction(t['raw']) == c['EVM']; assert '0x' + ref.raw_transaction.hex().removeprefix('0x') == t['raw']
    assert Account.recover_message(encode_defunct(hexstr=c['msg']), signature=c['msgSig']) == c['EVM']; assert low(bytes.fromhex(c['msgSig'][2:])); assert Account.recover_message(encode_typed_data(full_message=json.loads(c['typed'])), signature=c['typedSig']) == c['EVM']
    # Bitcoin: outputs, fee and each input's signature
    b = c['btc']; tx = CTransaction.deserialize(bytes.fromhex(b['raw'])); pub = b84.PublicKey().RawCompressed().ToBytes(); outs = [(o.nValue, str(CBitcoinAddress.from_scriptPubKey(o.scriptPubKey))) for o in tx.vout]
    assert outs == [(b['amount'], b['to'])] + ([(b['change'], c['BTC'])] if b['change'] else []); assert sum(x['value'] for x in b['in']) - sum(o[0] for o in outs) == b['fee'] <= 60000
    assert [(b2lx(i.prevout.hash), i.prevout.n) for i in tx.vin] == [(x['txid'], x['vout']) for x in b['in']]
    for n, x in enumerate(b['in']):
        sig, pk = list(tx.wit.vtxinwit[n].scriptWitness); assert pk == pub and sig[-1] == SIGHASH_ALL
        hsh = SignatureHash(CScript([OP_DUP, OP_HASH160, h160(pub), OP_EQUALVERIFY, OP_CHECKSIG]), tx, n, SIGHASH_ALL, amount=x['value'], sigversion=SIGVERSION_WITNESS_V0); assert CPubKey(pub).verify(hsh, sig[:-1])
    # Solana: solders reads and verifies the transaction, then the instructions are compared
    s = c['sol']; me = Pubkey.from_string(c['SOL']); to = Pubkey.from_string(s['to']); prog = Pubkey.from_string(s['program']); mint = Pubkey.from_string(s['mint']); ata = Pubkey.from_string('ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL')
    acc = lambda o: Pubkey.find_program_address([bytes(o), bytes(prog), bytes(mint)], ata)[0]
    for k in ('coin', 'token'):
        x = SolTx.from_bytes(bytes.fromhex(s[k])); x.verify(); m = x.message; assert str(m.recent_blockhash) == s['block'] and m.account_keys[0] == me and m.header.num_required_signatures == 1; last = m.instructions[-1]; ac = [m.account_keys[i] for i in last.accounts]; h = m.header; w = [i < h.num_required_signatures - h.num_readonly_signed_accounts or h.num_required_signatures <= i < len(m.account_keys) - h.num_readonly_unsigned_accounts for i in last.accounts]
        if k == 'coin': assert str(m.account_keys[last.program_id_index]) == '1' * 32 and ac == [me, to] and w == [True, True] and bytes(last.data) == struct.pack('<IQ', 2, s['amount'])
        else: assert m.account_keys[last.program_id_index] == prog and ac == [acc(me), mint, acc(to), me] and w[:3] == [True, False, True] and bytes(last.data) == struct.pack('<BQB', 12, s['amount'], s['decimals'])
    # TRON: the message is taken apart by hand and the signer recovered
    r = c['tron']; un = lambda a: base58.b58decode_check(a)
    for k in ('coin', 'token'):
        z = proto(bytes.fromhex(r[k])); raw, sig = z[1], z[2]; assert low(sig); pk = keys.Signature(sig).recover_public_key_from_msg_hash(hashlib.sha256(raw).digest()); assert base58.b58encode_check(b'\x41' + pk.to_canonical_address()).decode() == c['TRON']
        q = proto(raw); con = proto(q[11]); v = proto(proto(con[2])[2]); assert v[1] == un(c['TRON']); assert q[1] == r['number'].to_bytes(8, 'big')[6:8] and q[4] == bytes.fromhex(r['id'])[8:16] and q[8] - q[14] == 600000
        if k == 'coin': assert con[1] == 1 and v[2] == un(r['to']) and v[3] == r['amount'] and 18 not in q
        else: assert con[1] == 31 and v[2] == un(r['contract']) and v[4].hex() == 'a9059cbb' + un(r['to'])[1:].hex().zfill(64) + hex(r['amount'])[2:].zfill(64) and q[18] == 30_000_000
    done += 1
print('all good', done, 'wallets')
