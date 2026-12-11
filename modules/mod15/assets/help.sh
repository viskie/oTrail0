# Sourced inside a subshell by the help function. No discovered executable is launched.
all=0; mode=list; query=; color=0
[ -t 1 ] && [ -z "${NO_COLOR:-}" ] && color=1
while [ "$#" -gt 0 ]; do
  case "$1" in
    --all) all=1;;
    --no-color) color=0;;
    --search) shift; [ "$#" -gt 0 ] || { echo 'help --search TERM' >&2; return 64; }; mode=search; query=$1;;
    --*) echo 'help [--all] [--no-color] [COMMAND | --search TERM]' >&2; return 64;;
    *) mode=exact; query=$1;;
  esac
  shift
done
case "$OTRAIL_BACKEND" in
 android) awk=/system/bin/awk; sort=/system/bin/sort;;
 deb) awk=/usr/bin/awk; sort=/usr/bin/sort;;
 *) echo 'Unknown shell backend' >&2; return 69;;
esac
inventory() {
  printf 'help\tmodule\tregistered\ngpu\tmodule\tregistered; hardware probed by gpu info\n'
  if [ -n "${BASH_VERSION:-}" ]; then
    compgen -b | while IFS= read -r b; do printf '%s\tbuiltin\tshell\n' "$b"; done
    compgen -k | while IFS= read -r b; do printf '%s\tkeyword\tshell\n' "$b"; done
  else
    # mksh has no compgen. Lookup candidates with its own whence builtin;
    # only verified builtins/keywords survive. Never probe a candidate by executing it.
    candidates=$(/system/bin/toybox strings -n 2 /system/bin/sh 2>/dev/null |
      "$awk" 'length($0)<40 && /^[[:alpha:]_][[:alnum:]_]*$/{print}' | "$sort" -u)
    whence -v $candidates 2>/dev/null | "$awk" '/ is a (special |shell )?builtin| is a reserved word/{printf "%s\tbuiltin\tshell\n",$1}'
    for b in ! "." "{" "}" "[[" "]]" : . '[' '[[' alias alloc autoload bg bind break builtin cat cd chdir command continue dirs disown echo eval exec exit export false fc fg getopts hash history jobs kill let local print printf pushd popd pwd read readonly realpath rename return set shift sleep source suspend test time times trap true typeset ulimit umask unalias unset wait whence if then elif else fi for while until do done case esac function select in; do
      case "$(whence -v "$b" 2>/dev/null)" in *builtin*|*reserved*|*keyword*) printf '%s\tbuiltin\tshell\n' "$b";; esac
    done
  fi
  alias | "$awk" -F= '{n=$1;sub(/^alias /,"",n);if(n!="")printf "%s\talias\tshell\n",n}'
  if [ -n "${BASH_VERSION:-}" ]; then compgen -A function; else typeset +f; fi |
    "$awk" '{gsub(/\(\)$/,"",$NF);if($NF!="")printf "%s\tfunction\tshell\n",$NF}'
  # Preserve empty PATH components (current directory) and spaces in names.
  remaining="$PATH:"
  while [ -n "$remaining" ]; do
    d=${remaining%%:*}; remaining=${remaining#*:}; scan_dir "${d:-.}" PATH
  done
  if [ "$OTRAIL_BACKEND" = android ]; then
    for d in /system/bin /system/xbin /system_ext/bin /system_ext/xbin /product/bin /product/xbin /vendor/bin /vendor/xbin /odm/bin /odm/xbin /apex/*/bin; do
      scan_tree "$d"
    done
  fi
  case "$OTRAIL_BACKEND" in android) toyboxes=/system/bin/toybox;; deb) toyboxes=/usr/bin/toybox;; esac
  for tb in $toyboxes; do
    [ -x "$tb" ] || continue
    "$tb" | "$awk" -v src="$tb" '{for(i=1;i<=NF;i++)printf "%s\t%s applet\tlisted\n",$i,src}'
  done
}
scan_tree(){
  [ -d "$1" ] && [ -r "$1" ] || return 0
  case ":$PATH:" in *":$1:"*) ;; *) scan_dir "$1" off-PATH;; esac
  for sub in "$1"/*; do
    [ -d "$sub" ] && [ ! -L "$sub" ] && scan_tree "$sub"
  done
}
scan_dir(){
  [ -d "$1" ] && [ -r "$1" ] || return 0
  for p in "$1"/* "$1"/.[!.]* "$1"/..?*; do
    [ -f "$p" ] && [ -x "$p" ] || continue
    printf '%s\t%s (%s)\texecutable; operation may require permission\n' "${p##*/}" "$p" "$2"
  done
}
inventory | LC_ALL=C "$sort" -u | "$awk" -F '\t' -v all="$all" -v mode="$mode" -v q="$query" -v color="$color" -v backend="$OTRAIL_BACKEND" '
BEGIN {n=split("Shell|Files|Text & Pipes|Archives & Hashes|Processes|Network|Android Services|Diagnostics|GPU|Other",groups,"[|]")}
function group(k){
 if(k=="gpu")return 9
 if(k=="help" || builtin[k])return 1
 if(k~/^(ls|cd|pwd|mkdir|rmdir|find|cp|mv|rm|touch|chmod|chown|stat|df|du|ln|readlink|realpath|mount|umount)$/)return 2
 if(k~/^(cat|head|tail|sort|uniq|cut|tr|wc|tee|sed|awk|grep|xargs|diff|printf)$/)return 3
 if(k~/^(tar|gzip|gunzip|zip|unzip|xz|bzip2|cksum|.*sum)$/)return 4
 if(k~/^(ps|top|kill|pgrep|pkill|nice|renice|sleep|timeout)$/)return 5
 if(k~/^(ip|ss|ping|nc|netstat|curl|wget|ssh|scp|ifconfig|netcat)$/)return 6
 if(k~/^(am|cmd|pm|service|dumpsys|settings|content|input|svc)$/)return 7
 if(k~/^(getprop|logcat|dmesg|uname|id|free|uptime|strace)$/)return 8
 return 10
}
function description(k){
 if(k=="gpu")return "Vulkan compute; example: gpu selftest"
 if(k=="help")return "Discover commands; example: help --search files"
 if(k=="ls")return "List files; example: ls -la"
 if(k=="pwd")return "Print current directory; example: pwd"
 if(k=="grep")return "Filter matching lines; example: grep -n pattern file"
 if(k=="ps")return "List processes; example: ps -A"
 if(k=="id")return "Show process identity; example: id"
 return ""
}
NF>=3 {k=$1; if(!(k in seen)){seen[k]=1;names[++count]=k;first[k]=$2 " [" $3 "]"}
 if($2=="builtin" || $2=="keyword" || $2=="alias" || $2=="function")builtin[k]=1
 origins[k]=origins[k] (origins[k]?" ; ":"") $2 " [" $3 "]"}
END {
 for(g=1;g<=n;g++){printed=0;for(i=1;i<=count;i++){
 k=names[i];if(group(k)!=g)continue
 if(mode=="exact" && k!=q)continue
 if(mode=="search" && !index(tolower(k " " groups[g] " " description(k) " " origins[k]),tolower(q)))continue
 if(!printed++){printf "%s%s · %s%s\n",color?"\033[36;1m":"",groups[g],backend,color?"\033[0m":""}
 printf "  %s  %s%s\n",k,(all || mode=="exact")?origins[k]:first[k],description(k)?" — " description(k):""
 found=1
 }}
 if(!found){print "No matching command";exit 1}
}'
