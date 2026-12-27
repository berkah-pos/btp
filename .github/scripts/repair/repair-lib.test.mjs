import test from 'node:test';
import {generateKeyPairSync,verify} from 'node:crypto';
import assert from 'node:assert/strict';
import{isEligibleRun,isEligiblePullRequest,allowedPatchPath,validateNameStatus,countLeadingRepairCommits,capUtf8,sanitizeLog,createGitHubAppJwt,hasNoUntrackedFiles,isRegularSourceMode,tailUtf8,MAX_LOG_BYTES,MAX_LOG_DOWNLOAD_BYTES,MAX_DIFF_BYTES}from'./repair-lib.mjs';
const sha='a'.repeat(40),run={repository:{full_name:'berkah-pos/btp'},event:'pull_request',conclusion:'failure',head_repository:{full_name:'berkah-pos/btp'},head_sha:sha,pull_requests:[{number:77}]};
const pr={number:77,state:'open',base:{ref:'main',repo:{full_name:'berkah-pos/btp'}},head:{ref:'fix/ui',sha,repo:{full_name:'berkah-pos/btp'}}};
test('only same-repository failed PR runs are eligible',()=>{assert.equal(isEligibleRun(run),true);for(const c of[{event:'push'},{conclusion:'success'},{head_repository:{full_name:'fork/btp'}},{repository:{full_name:'other/repo'}},{head_sha:'bad'},{pull_requests:[]}])assert.equal(isEligibleRun({...run,...c}),false);});
test('PR must be open, same-repository, based on main and match exact SHA',()=>{assert.equal(isEligiblePullRequest(pr,run),true);assert.equal(isEligiblePullRequest({...pr,state:'closed'},run),false);assert.equal(isEligiblePullRequest({...pr,base:{...pr.base,ref:'release'}},run),false);assert.equal(isEligiblePullRequest({...pr,head:{...pr.head,repo:{full_name:'fork/btp'}}},run),false);assert.equal(isEligiblePullRequest({...pr,head:{...pr.head,sha:'b'.repeat(40)}},run),false);});
test('path allowlist permits UI/layout only and excludes sensitive domains',()=>{assert.equal(allowedPatchPath('app/src/main/java/example/ui/Foo.kt'),true);assert.equal(allowedPatchPath('app/src/main/res/layout/screen.xml'),true);assert.equal(allowedPatchPath('app/src/main/java/example/ui/settings/SettingsScreen.kt'),true);for(const p of['app/src/main/java/example/ui/products/ProductsScreen.kt','app/src/main/java/example/ui/cashier/CashierScreen.kt','app/src/main/java/example/ui/dashboard/DashboardScreen.kt','app/src/main/java/example/ui/settings/SettingsViewModel.kt','app/src/main/java/example/domain/Checkout.kt','.github/workflows/x.yml','app/src/test/java/Foo.kt','app/src/main/java/example/ui/payment/Pay.kt','app/src/main/java/example/ui/QrisScreen.kt','app/src/main/java/example/ui/LicenceScreen.kt','gradle/libs.versions.toml','app/src/main/assets/a.kt','app/src/main/java/../../README.md','/app/src/main/A.kt','app/src/main/java/example/ui/Foo.sh','app/src/main/java/example/ui/Foo\\Bar.kt'])assert.equal(allowedPatchPath(p),false,p);});
test('patch metadata permits only up to eight modifications to existing allowed files',()=>{assert.deepEqual(validateNameStatus('M\tapp/src/main/java/example/ui/Foo.kt'),{ok:true,paths:['app/src/main/java/example/ui/Foo.kt']});for(const s of['A\tapp/src/main/java/example/ui/Foo.kt','D\tapp/src/main/java/example/ui/Foo.kt','R100\tapp/src/main/java/example/ui/Foo.kt\tapp/src/main/java/example/ui/Bar.kt','M\t.github/workflows/x.yml',Array.from({length:9},(_,i)=>'M\tapp/src/main/java/example/ui/F'+i+'.kt').join('\n')])assert.equal(validateNameStatus(s).ok,false);});
test('repair limit counts only consecutive bot commits',()=>{assert.equal(countLeadingRepairCommits(['BTP-AI-REPAIR: one','BTP-AI-REPAIR: two','human']),2);assert.equal(countLeadingRepairCommits(['human','BTP-AI-REPAIR: old']),0);});
test('UTF-8 cap and log redaction are enforced',()=>{assert.ok(Buffer.byteLength(capUtf8('ééé',4),'utf8')<=4);const s=sanitizeLog('Bearer abcdefghijklmnopqrstuvwxyz ghp_abcdefghijklmnopqrstuvwxyz123456 sk-abcdefghijklmnopqrstuvwxyz123456');assert.equal(s.includes('ghp_abcdefghijklmnopqrstuvwxyz123456'),false);assert.equal(s.includes('sk-abcdefghijklmnopqrstuvwxyz123456'),false);assert.equal(s.includes('Bearer abcdefghijklmnopqrstuvwxyz'),false);assert.match(sanitizeLog('API_KEY=supersecret password: hello'),/\[REDACTED\]/);assert.doesNotMatch(sanitizeLog('-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----'),/abc/);});
test('GitHub App JWT uses RS256, bounded lifetime and validated app ID',()=>{
 const pair=generateKeyPairSync('rsa',{modulusLength:2048});
 const privatePem=pair.privateKey.export({type:'pkcs8',format:'pem'});
 const publicKey=pair.publicKey;
 const jwt=createGitHubAppJwt('123456',privatePem,1700000000);
 const [header,payload,signature]=jwt.split('.');
 assert.equal(JSON.parse(Buffer.from(header,'base64url').toString()).alg,'RS256');
 const claims=JSON.parse(Buffer.from(payload,'base64url').toString());
 assert.equal(claims.iss,'123456');
 assert.equal(claims.iat,1699999940);
 assert.equal(claims.exp,1700000540);
 assert.equal(verify('RSA-SHA256',Buffer.from(header+'.'+payload),publicKey,Buffer.from(signature,'base64url')),true);
 assert.throws(()=>createGitHubAppJwt('not-an-id',privatePem,1700000000));
});

test('patch publisher rejects untracked additions and non-regular source modes',()=>{
 assert.equal(hasNoUntrackedFiles(''),true);
 assert.equal(hasNoUntrackedFiles('app/src/main/java/example/ui/New.kt'),false);
 assert.equal(isRegularSourceMode('100644'),true);
 for(const mode of ['100755','120000','160000','040000'])assert.equal(isRegularSourceMode(mode),false);
});

test('diagnostic log retention keeps the tail within strict byte limits',()=>{
 const source='EARLY_DIAGNOSTIC '.repeat(10000)+'FINAL_ASSERTION_FAILURE';
 const tail=tailUtf8(source,64);
 assert.ok(Buffer.byteLength(tail,'utf8')<=64);
 assert.ok(tail.includes('FINAL_ASSERTION_FAILURE'));
 assert.equal(MAX_LOG_BYTES,32*1024);
 assert.equal(MAX_DIFF_BYTES,48*1024);
 assert.equal(MAX_LOG_DOWNLOAD_BYTES,5*1024*1024);
});
