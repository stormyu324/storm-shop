# 部署到 Google Cloud

适合顾客主要在海外的商城。**注意：中国大陆访问 Google Cloud 不稳定（基本不可用）**，顾客以大陆为主时请选国内云。

两种方式，按规模选：

| | 方式 A：一台云服务器（Compute Engine） | 方式 B：全托管（Cloud Run + Cloud SQL） |
|---|---|---|
| 做法 | 直接用现成的集群部署（`docker-compose.cluster.yml`） | 应用、数据库、Redis、图片都交给 Google 托管 |
| 适合 | 刚开业、订单量不大，想省钱、步骤少 | 订单量上来，要多台机器、自动扩容、数据库自动备份和故障切换 |
| 大致费用 | 约 100–150 美元/月（4 核 16G 服务器 + 硬盘 + 快照） | 约 250–400 美元/月起（视实例数、数据库规格） |
| 高可用 | 一台机器，坏了要从快照或备份恢复 | 应用多实例跨可用区；数据库可开高可用自动切换 |

下面的命令都在装好 [gcloud 命令行](https://cloud.google.com/sdk/docs/install) 的电脑上执行（也可以用 Google Cloud 控制台网页里的 Cloud Shell）。
先设置好项目和地区（地区选离顾客近的，例如美国西部 `us-west1`、欧洲 `europe-west1`、东南亚 `asia-southeast1`）：

```bash
gcloud config set project 你的项目ID
gcloud config set compute/region us-west1
gcloud config set compute/zone us-west1-b
```

---

## 方式 A：一台云服务器 + 现成的集群部署

和 [docs/deploy-cluster.md](deploy-cluster.md) 的步骤完全一样，只是服务器换成 Google Cloud 的。

### 1. 固定公网 IP 和防火墙

```bash
gcloud compute addresses create shop-ip --region=us-west1
gcloud compute addresses describe shop-ip --region=us-west1 --format='value(address)'
gcloud compute firewall-rules create shop-web --allow=tcp:80,tcp:443 --target-tags=shop-web
```

把域名的 A 记录指向上面显示的 IP。

### 2. 创建服务器

```bash
gcloud compute instances create shop-1 \
  --machine-type=e2-standard-4 \
  --image-family=ubuntu-2404-lts-amd64 --image-project=ubuntu-os-cloud \
  --boot-disk-size=100GB --boot-disk-type=pd-balanced \
  --address=shop-ip --tags=shop-web
```

SSH 登录：`gcloud compute ssh shop-1`。登录后安装 Docker（`curl -fsSL https://get.docker.com | sh`），
然后按 [docs/deploy-cluster.md](deploy-cluster.md) 从“第一次部署”开始做：生成密钥文件、配置网址、申请 Let's Encrypt 证书、启动。

这种方式下 Nginx 直接面对顾客，看到的就是真实 IP，**不需要**设置 `TRUSTED_PROXIES`。

### 3. 备份

集群自带的每日数据库备份放在服务器硬盘上，硬盘坏了会一起丢，还需要两层保护：

**硬盘快照**（整机恢复用，每天一次，保留 14 天）：

```bash
gcloud compute resource-policies create snapshot-schedule shop-daily \
  --region=us-west1 --daily-schedule --start-time=19:00 --max-retention-days=14
gcloud compute disks add-resource-policies shop-1 --resource-policies=shop-daily --zone=us-west1-b
```

**备份复制到 Cloud Storage**（异地保存）：建一个存储桶，用服务器自带的身份上传：

```bash
gcloud storage buckets create gs://你的桶名-backup --location=us-west1 --uniform-bucket-level-access
# 给服务器的服务账号写权限（服务账号邮箱在 gcloud compute instances describe shop-1 里能看到）
gcloud storage buckets add-iam-policy-binding gs://你的桶名-backup \
  --member=serviceAccount:服务器服务账号邮箱 --role=roles/storage.objectCreator
```

创建服务器时需要加 `--scopes=storage-rw`（已经建好的服务器：先停机，`gcloud compute instances set-service-account` 改权限范围）。
然后在服务器上每天把备份目录同步上去（`crontab -e` 加一行）：

```
30 4 * * * gcloud storage rsync -r /你的项目目录/backups gs://你的桶名-backup/db
```

存储桶可以在控制台设“保留策略”和“生命周期”（例如 90 天后自动删除），防止误删和无限增长。

### 4. 监控

集群自带的 Prometheus / Grafana / 告警照常用（`--profile monitoring`）。另外建议在 Google Cloud 控制台
“Monitoring → 正常运行时间检查”加一个对 `https://你的域名/actuator/health` 的检查，服务器整台宕机时也能收到邮件。

---

## 方式 B：全托管

```
顾客 ──HTTPS──> 全球负载均衡（托管证书） ──> Cloud Run（2 个以上实例）
                                              │  私有网络
                                              ├─> Cloud SQL（MySQL 8）
                                              └─> Memorystore（Redis）
商品图片 ──> Cloud Storage（S3 兼容接口）
密码和密钥 ──> Secret Manager
```

### 1. 开通服务和网络

```bash
gcloud services enable run.googleapis.com sqladmin.googleapis.com redis.googleapis.com \
  secretmanager.googleapis.com artifactregistry.googleapis.com cloudbuild.googleapis.com \
  servicenetworking.googleapis.com compute.googleapis.com

# 给 Cloud SQL 预留私有网段并连到默认网络（只需一次）
gcloud compute addresses create google-managed-services --global --purpose=VPC_PEERING \
  --prefix-length=16 --network=default
gcloud services vpc-peerings connect --service=servicenetworking.googleapis.com \
  --ranges=google-managed-services --network=default
```

### 2. 数据库（Cloud SQL）

```bash
gcloud sql instances create shop-db --database-version=MYSQL_8_0 \
  --tier=db-custom-2-8192 --region=us-west1 \
  --network=default --no-assign-ip \
  --availability-type=REGIONAL \
  --backup-start-time=19:00 --enable-bin-log --retained-backups-count=14 \
  --database-flags=character_set_server=utf8mb4
gcloud sql databases create shop --instance=shop-db --charset=utf8mb4 --collation=utf8mb4_bin
gcloud sql users create shop --instance=shop-db --password='（生成一个强密码，下面存进 Secret Manager）'
gcloud sql instances describe shop-db --format='value(ipAddresses[0].ipAddress)'   # 记下私有 IP
```

- `--availability-type=REGIONAL` 是高可用（主库坏了自动切到另一个可用区），费用约翻倍；刚开始可以用 `ZONAL`
- 自动备份 + 二进制日志 = 可以恢复到任意时间点（控制台“备份”页操作），集群里的 backup 服务就不需要了
- 库的排序规则必须是 `utf8mb4_bin`，和集群部署一致

表结构由程序启动时自动建好（Flyway），不用手工导入。

### 3. Redis（Memorystore）

```bash
gcloud redis instances create shop-redis --size=1 --region=us-west1 --redis-version=redis_7_2 \
  --network=default --enable-auth
gcloud redis instances describe shop-redis --region=us-west1 --format='value(host)'   # 记下 IP
gcloud redis instances get-auth-string shop-redis --region=us-west1                   # 存进 Secret Manager，不要贴到别处
```

不要开“传输加密”（本程序连 Redis 不走 TLS；Redis 只在私有网络里，外部访问不到）。

### 4. 商品图片（Cloud Storage）

Cloud Run 的实例硬盘是临时的，图片必须放对象存储。本程序用 S3 兼容接口对接 Cloud Storage：

```bash
gcloud storage buckets create gs://你的桶名-images --location=us-west1 --uniform-bucket-level-access
# 图片要能公开访问
gcloud storage buckets add-iam-policy-binding gs://你的桶名-images --member=allUsers --role=roles/storage.objectViewer
# 建一个专用服务账号和 HMAC 密钥（相当于 S3 的 Access Key / Secret Key）
gcloud iam service-accounts create shop-images
gcloud storage buckets add-iam-policy-binding gs://你的桶名-images \
  --member=serviceAccount:shop-images@你的项目ID.iam.gserviceaccount.com --role=roles/storage.objectAdmin
gcloud storage hmac create shop-images@你的项目ID.iam.gserviceaccount.com
```

最后一条命令会显示 `accessId` 和 `secret`：`accessId` 填 `S3_ACCESS_KEY`，`secret` 直接存进 Secret Manager（只显示这一次）。

对应的配置：

```
STORAGE_TYPE=s3
S3_ENDPOINT=https://storage.googleapis.com
S3_REGION=auto
S3_BUCKET=你的桶名-images
S3_PATH_STYLE=true
S3_PUBLIC_BASE_URL=https://storage.googleapis.com/你的桶名-images
```

想用自己的图片域名和 CDN：负载均衡里加一个“后端存储桶”并开启 Cloud CDN，`S3_PUBLIC_BASE_URL` 改成那个域名。

### 5. 密码和密钥（Secret Manager）

集群部署把密钥放在 `secrets/` 文件夹里；Cloud Run 改用 Secret Manager，作为环境变量注入，名字和 `secrets/` 里的文件名相同。
用 `printf` 从键盘输入，避免密钥留在命令历史里：

```bash
for name in ADMIN_PASSWORD DB_PASSWORD REDIS_PASSWORD STRIPE_SECRET_KEY STRIPE_WEBHOOK_SECRET S3_SECRET_KEY METRICS_TOKEN; do
  read -rs "v?$name: " && echo   # bash 用：read -rsp "$name: " v
  printf '%s' "$v" | gcloud secrets create "$name" --data-file=- --replication-policy=automatic
done
```

按需再加：`ADMIN_TOTP_SECRET`（后台两步验证）、`PAYPAL_CLIENT_SECRET`、`ANTHROPIC_API_KEY`、`SPRING_MAIL_PASSWORD`（发信密码）。

允许 Cloud Run 读取：

```bash
gcloud iam service-accounts create shop-run
for name in ADMIN_PASSWORD DB_PASSWORD REDIS_PASSWORD STRIPE_SECRET_KEY STRIPE_WEBHOOK_SECRET S3_SECRET_KEY METRICS_TOKEN; do
  gcloud secrets add-iam-policy-binding "$name" \
    --member=serviceAccount:shop-run@你的项目ID.iam.gserviceaccount.com --role=roles/secretmanager.secretAccessor
done
```

### 6. 镜像（Artifact Registry）

GitHub 上发布的镜像（ghcr.io）是私有的，Cloud Run 拉不到，直接在 Google Cloud 里构建一份：

```bash
gcloud artifacts repositories create shop --repository-format=docker --location=us-west1
git checkout v1.0.2   # 换成要部署的版本
gcloud builds submit --tag us-west1-docker.pkg.dev/你的项目ID/shop/storm-shop:v1.0.2
```

### 7. 部署应用（Cloud Run）

普通配置写进一个文件 `run-env.yaml`（不含密码，可以放心保存）：

```yaml
SPRING_PROFILES_ACTIVE: prod
ADMIN_USERNAME: admin
PUBLIC_BASE_URL: https://shop.example.com
STORE_LEGAL_NAME: 公司或个体户的法定名称
STORE_ADDRESS: 经营地址
STORE_EMAIL: support@example.com
DB_URL: jdbc:mysql://数据库私有IP:3306/shop?sslMode=REQUIRED&serverTimezone=UTC
DB_USERNAME: shop
DB_POOL_MAX: "10"
REDIS_ENABLED: "true"
REDIS_HOST: Redis的IP
REDIS_PORT: "6379"
STORAGE_TYPE: s3
S3_ENDPOINT: https://storage.googleapis.com
S3_REGION: auto
S3_BUCKET: 你的桶名-images
S3_PATH_STYLE: "true"
S3_ACCESS_KEY: 上面 HMAC 的 accessId
S3_PUBLIC_BASE_URL: https://storage.googleapis.com/你的桶名-images
# 负载均衡的公网 IP（第 8 步建好后填上，再重新部署一次）
TRUSTED_PROXIES: 34\.111\.22\.33
```

```bash
gcloud run deploy storm-shop \
  --image=us-west1-docker.pkg.dev/你的项目ID/shop/storm-shop:v1.0.2 \
  --region=us-west1 --service-account=shop-run@你的项目ID.iam.gserviceaccount.com \
  --cpu=2 --memory=2Gi --min-instances=2 --max-instances=6 --concurrency=80 \
  --no-cpu-throttling --cpu-boost \
  --network=default --subnet=default --vpc-egress=private-ranges-only \
  --ingress=internal-and-cloud-load-balancing --no-allow-unauthenticated \
  --env-vars-file=run-env.yaml \
  --set-secrets=ADMIN_PASSWORD=ADMIN_PASSWORD:latest,DB_PASSWORD=DB_PASSWORD:latest,REDIS_PASSWORD=REDIS_PASSWORD:latest,STRIPE_SECRET_KEY=STRIPE_SECRET_KEY:latest,STRIPE_WEBHOOK_SECRET=STRIPE_WEBHOOK_SECRET:latest,S3_SECRET_KEY=S3_SECRET_KEY:latest,METRICS_TOKEN=METRICS_TOKEN:latest
gcloud run services add-iam-policy-binding storm-shop --region=us-west1 --member=allUsers --role=roles/run.invoker
```

几个必须的参数：

- `--min-instances=2 --no-cpu-throttling`：本程序有后台定时任务（发邮件、关闭超时未付款订单、支付对账），实例不能缩到 0，也不能在没有请求时冻结 CPU
- `--network ... --vpc-egress=private-ranges-only`：通过私有网络连 Cloud SQL 和 Redis；Stripe / PayPal 等外部接口照常走公网
- `--ingress=internal-and-cloud-load-balancing`：只能通过负载均衡访问，顾客不能绕过 HTTPS 域名直连
- `DB_POOL_MAX`：每个实例的数据库连接数 × 最多实例数，要小于 Cloud SQL 的最大连接数（2 核 8G 默认约 4000，一般够用）

### 8. 域名和 HTTPS（全球负载均衡）

```bash
gcloud compute addresses create shop-lb-ip --global
gcloud compute addresses describe shop-lb-ip --global --format='value(address)'   # 域名 A 记录指向它
gcloud compute network-endpoint-groups create shop-neg --region=us-west1 \
  --network-endpoint-type=serverless --cloud-run-service=storm-shop
gcloud compute backend-services create shop-backend --global --load-balancing-scheme=EXTERNAL_MANAGED
gcloud compute backend-services add-backend shop-backend --global \
  --network-endpoint-group=shop-neg --network-endpoint-group-region=us-west1
gcloud compute url-maps create shop-lb --default-service=shop-backend
gcloud compute ssl-certificates create shop-cert --domains=shop.example.com --global
gcloud compute target-https-proxies create shop-https --url-map=shop-lb --ssl-certificates=shop-cert
gcloud compute forwarding-rules create shop-https-rule --global --load-balancing-scheme=EXTERNAL_MANAGED \
  --address=shop-lb-ip --target-https-proxy=shop-https --ports=443
```

托管证书在域名解析生效后 15–60 分钟自动签发。HTTP 自动跳转 HTTPS：控制台“负载均衡 → 编辑 → 前端”加一个 HTTP 80 端口的重定向规则。
需要防攻击时，可以给 `shop-backend` 挂 Cloud Armor 安全策略（WAF、按 IP 限流）。

### 9. 确认顾客的真实 IP（必须做）

负载均衡在公网上，程序默认不信任它转发的 `X-Forwarded-For`，会把所有顾客都当成负载均衡这一个 IP——
验证码、下单、AI 导购的限流，以及优惠码防试探，就会让所有顾客共用一份额度，一个人刷满全站都被挡住。

1. 把 `run-env.yaml` 里 `TRUSTED_PROXIES` 改成第 8 步负载均衡的公网 IP（点号前加反斜杠，这是正则），重新执行 `gcloud run deploy`
2. 用管理员账号登录后台，在同一个浏览器打开 `https://你的域名/api/admin/diagnostics/client-ip`
3. `clientIp` 应该是你自己的公网 IP（可以搜“我的 IP”对照）。如果显示的是负载均衡的 IP 或 `169.254.` 开头的地址，看 `xForwardedFor` 里剩下的最后一段，把它加进 `TRUSTED_PROXIES`（多个用 `|` 隔开）

`TRUSTED_PROXIES` 只写负载均衡自己的地址，不要写宽泛的网段，否则顾客可以伪造 IP 绕过限流。

### 10. Stripe 回调地址、监控和日志

- Stripe 后台的 Webhook 地址改成 `https://你的域名/stripe/webhook`（和集群部署相同）
- **日志**：程序输出的 JSON 日志自动进入 Cloud Logging，按级别、订单号搜索都可以
- **告警**：在 Cloud Monitoring 建：
  - 正常运行时间检查：`https://你的域名/actuator/health`
  - 日志告警：`severity>=ERROR` 每 5 分钟超过 10 条
  - Cloud SQL：CPU > 80%、硬盘 > 80%
  - Cloud Run：5xx 比例、实例数达到上限
- 想继续用自带的 Grafana 面板：Prometheus 抓取 `https://你的域名/actuator/prometheus`，带上 `METRICS_TOKEN`（见 [docs/operations.md](operations.md)）

### 11. 升级和回滚

```bash
git checkout 新版本号
gcloud builds submit --tag us-west1-docker.pkg.dev/你的项目ID/shop/storm-shop:新版本号
gcloud run deploy storm-shop --image=us-west1-docker.pkg.dev/你的项目ID/shop/storm-shop:新版本号 --region=us-west1
```

Cloud Run 会先启动新版本、健康后再切流量，不停业。回滚：控制台“修订版本”里把流量切回上一个版本，
或 `gcloud run services update-traffic storm-shop --to-revisions=上一个修订版本名=100 --region=us-west1`。
带数据库迁移的版本回滚前先看 CHANGELOG 的升级说明（迁移只加不删，旧版本一般可以直接跑在新表结构上）。

---

## 常见问题

**上传商品图片失败，日志里有 `x-amz-checksum` / `aws-chunked` 相关错误**
1.0.2 及更早的版本用的 AWS SDK 默认校验方式 Cloud Storage 不支持，请升级到包含本文档的版本。

**后台登录后马上又退出**
多个实例之间的登录状态存在 Redis 里，检查 `REDIS_ENABLED=true` 和 Redis 地址、密码；以及 `PUBLIC_BASE_URL` 必须是 `https://` 开头的正式域名。

**启动失败，日志说连不上数据库**
检查 Cloud Run 是否加了 `--network` / `--vpc-egress` 参数，以及 `DB_URL` 用的是 Cloud SQL 的**私有** IP。
