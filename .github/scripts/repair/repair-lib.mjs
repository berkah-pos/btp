import {sign} from 'node:crypto';
export const REPO='berkah-pos/btp';
export const MAX_LOG_BYTES=32*1024;
export const MAX_LOG_DOWNLOAD_BYTES=5*1024*1024;
export const MAX_DIFF_BYTES=48*1024;
export const MAX_REPAIR_COMMITS=2;
const BLOCKED=/(^|\/)(\.github|gradle|release|keystore|signing|payment|qris|license|licence|billing|pricing|settlement|signature|crypto|auth|security|inventory|stock|sales|transaction|database|migration|products?|purchases?|cashier|checkout|history|receipts?|refunds?|reversals?|profits?|finance|reports?|hpp|price|tax|discount|omzet|revenue|bank|wallet|merchant|dashboard|backup)(\/|$)/i;
const BLOCKED_SOURCE_TYPE=/(?:ViewModel|Repository|Dao|UseCase|Validator|Calculator|Parser|Service|Manager|Provider|Engine|Policy|Model|Entity|State|DataSource)\.kt$/i;
export function isEligibleRun(r){return Boolean(r&&r.repository?.full_name===REPO&&r.event==='pull_request'&&r.conclusion==='failure'&&r.head_repository?.full_name===REPO&&/^[a-f0-9]{40}$/i.test(r.head_sha||'')&&Array.isArray(r.pull_requests)&&r.pull_requests.length===1);}
export function isEligiblePullRequest(p,r){return Boolean(p&&p.state==='open'&&p.base?.ref==='main'&&p.base?.repo?.full_name===REPO&&p.head?.repo?.full_name===REPO&&p.head?.ref&&p.head.ref!=='main'&&p.head.sha===r.head_sha&&p.number===r.pull_requests?.[0]?.number);}
export function allowedPatchPath(p){if(typeof p!=='string'||p.length>240||p.includes('..')||p.startsWith('/')||p.includes('\\'))return false;const source=/^app\/src\/main\/(java|kotlin)\//.test(p);const ui=/\/(ui|presentation|screens)\//.test(p);const layout=/^app\/src\/main\/res\/layout\//.test(p);if(!((source&&ui)||layout))return false;if(BLOCKED.test(p)||BLOCKED_SOURCE_TYPE.test(p)||/(payment|qris|licen[cs]e|billing|pricing|settlement|signature|crypto|auth|security|inventory|stock|sales|transaction|database|migration|product|purchase|cashier|checkout|receipt|refund|profit|finance|hpp|price|tax|discount|omzet|revenue)/i.test(p))return false;return /\.(kt|xml)$/.test(p);}
export function validateNameStatus(s){const lines=s.trim().split('\n').filter(Boolean);if(!lines.length||lines.length>8)return{ok:false,reason:'empty_or_too_many_files'};const paths=[];for(const line of lines){const[status,p,extra]=line.split('\t');if(status!=='M'||!p||extra||!allowedPatchPath(p)||paths.includes(p))return{ok:false,reason:'forbidden_change'};paths.push(p);}return{ok:true,paths};}
export function countLeadingRepairCommits(messages){let n=0;for(const m of messages){if(!m.startsWith('BTP-AI-REPAIR:'))break;n++;}return n;}
export function capUtf8(t,max){const b=Buffer.from(String(t),'utf8');return(b.length<=max?b:b.subarray(0,max)).toString('utf8');}
export function tailUtf8(t,max){const b=Buffer.from(String(t),'utf8');return(b.length<=max?b:b.subarray(b.length-max)).toString('utf8');}
export function sanitizeLog(t){return String(t).replace(/\u001b\[[0-?]*[ -/]*[@-~]/g,'').replace(/(Bearer\s+)[A-Za-z0-9._~+/-]+=*/gi,'$1[REDACTED]').replace(/(gh[pousr]_[A-Za-z0-9]{20,})/g,'[REDACTED_GITHUB_TOKEN]').replace(/(sk-[A-Za-z0-9_-]{20,})/g,'[REDACTED_API_KEY]').replace(/(api[_-]?key|token|secret|password|passwd)(\s*[=:]\s*)[^\s,;]+/gi,'$1$2[REDACTED]').replace(/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----/g,'[REDACTED_PRIVATE_KEY]');}
export function createGitHubAppJwt(appId,privateKey,nowSeconds=Math.floor(Date.now()/1000)){
  const id=String(appId);
  if(!/^\d+$/.test(id))throw new Error('Invalid GitHub App ID');
  if(typeof privateKey!=='string'||!privateKey.includes('PRIVATE KEY'))throw new Error('Invalid GitHub App private key');
  const header=Buffer.from(JSON.stringify({alg:'RS256',typ:'JWT'})).toString('base64url');
  const payload=Buffer.from(JSON.stringify({iat:nowSeconds-60,exp:nowSeconds+540,iss:id})).toString('base64url');
  const input=header+'.'+payload;
  return input+'.'+sign('RSA-SHA256',Buffer.from(input),privateKey).toString('base64url');
}
export function hasNoUntrackedFiles(output){return String(output).trim()==='';}
export function isRegularSourceMode(mode){return mode==='100644';}
