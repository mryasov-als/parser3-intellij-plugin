# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@USE
TestDebug.p


@auto[]
$TestType_2887[
	$.field_1892[^hash::create[]]
]
$test_user[^field_3754[]]
$TestType_2885[
	$.field_3755[]
	$.field_3756[]
	$.field_2374[]
	$.field_3757[]
	$.field_1806[]
	$.field_3758[]
	$.field_3759[]
	$.field_3760[]
	$.field_3761[]
	$.field_3762[]
	$.field_3763[]
	$.field_652[]
	$.field_1991[]
	$.field_3764[]
	$.field_1261[]
	$.field_3765[]
]

$TestType_3465[
	$.1[$.id(1) $.name[field_3766]]
	$.2[$.id(2) $.name[field_3767]]
	$.3[$.id(3) $.name[field_3768]]
	$.4[$.id(4) $.name[field_3769]]
	$.5[$.id(5) $.name[field_3770]]
	$.6[$.id(6) $.name[field_3771 field_3772]]
]

^if(^TestType_2885.contains[$test_user] && def $cookie:field_3773 && !in '/field_3774/'){
	$test_user[$cookie:field_3773]
}
$can_edit(^TestType_2885.contains[$test_user])
# Тестовый комментарий
# Тестовый комментарий
$TestType_2886[^hash::create[]]

$TestType_3466(1003)


^use[app/field_2870.p]
^use[app/field_2127.p]
^use[app/field_2392.p]
^use[app/field_3683.p]

@autouse[field_168]
^if(-f '/../data/classes/reports/${field_168}.p'){
	^use[/../data/classes/reports/${field_168}.p]
}{
	^use[${field_168}.p]
}


# Тестовый комментарий
# Тестовый комментарий
@field_3754[][locals]
$field_1760[^if(def $env:TestType_3780){$env:TestType_3780;$env:TestType_3781}]
^if($MAIN:TestType_3145){
	$field_1760[$MAIN:TestType_3782]
}
^if((!def $field_1760 || $field_1760 eq '') && def $env:REMOTE_ADDR){
	$field_3141[^inet:ip2name[$env:REMOTE_ADDR]]
	^if(^field_3141.pos[.at.field_1859.field_1205] > -1){
		$split[^field_3141.split[.at.field_1859.field_1205]]
		$field_1760[$split.field_759]
		^if(def $field_1760 && ^field_1760.right(3) eq '-field_3783'){
			$field_1760[^field_1760.replace[-field_3783;]]
		}
	}
	^if(^field_3141.pos[.field_3784.field_1859.field_1205] > -1){
		$split[^field_3141.split[.field_3784.field_1859.field_1205]]
		$field_1760[$split.field_759]
		^if(def $field_1760 && ^field_1760.right(3) eq '-field_3783'){
			$field_1760[^field_1760.replace[-field_3783;]]
		}
	}
}
^if($field_1760 eq 'field_3785'){$field_1760[field_3755]}
$result[$field_1760]


# Тестовый комментарий
# Тестовый комментарий
@field_3786[src][locals]
$result[$src]
^if(-f $src){
	$info[^file::stat[$src]]
	$result[$src?^info.mdate.unix-timestamp[]]
}


# Тестовый комментарий
@rusage[field_175][v;now;prefix;field_2833;line;field_3791]
$v[$status:rusage]
$now[^date::now[]]
$field_3791(^v.tv_usec.double[])
$prefix[[^now.sql-string[].^field_3791.format[%06.field_3081]] $env:REMOTE_ADDR: $field_175]
$field_2833[$v.utime $v.stime $request:uri]
$line[$prefix $field_2833 ^#0A]
^line.save[append;/rusage.log]
$result[]
