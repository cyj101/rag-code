# Elasticsearch 8.10.0 单节点镜像，预装 IK 中文分词插件。
# 构建上下文：docker/es/，由 docker/docker-compose.yml 的 elasticsearch 服务引用。
# 通过 build 阶段把插件装进镜像，避免容器每次启动时联网下载。
#
# 默认使用国内 Infini 镜像加速；如失败可改为 GitHub 官方 release：
#   ARG IK_PLUGIN_URL=https://github.com/medcl/elasticsearch-analysis-ik/releases/download/v8.10.0/elasticsearch-analysis-ik-8.10.0.zip
# 完全离线场景：先下载 zip 放进构建上下文，再以 file:///... 形式传入。
FROM docker.elastic.co/elasticsearch/elasticsearch:8.10.0

ARG IK_PLUGIN_URL=https://get.infini.cloud/elasticsearch/analysis-ik/8.10.0

RUN /usr/share/elasticsearch/bin/elasticsearch-plugin install --batch "${IK_PLUGIN_URL}"
