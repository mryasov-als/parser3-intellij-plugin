@field_238[]
<!TestType_4081 html>
<!-- Тестовый комментарий:  TestType_646 (c) TestType_647. TestType_648 TestType_4082 | https://test.com -->
<html field_4083="TestType_4084">
<head>
<title>TestType_3857 field_3951 field_3949</title>
</head>
<body>
	^field_4085[]
</body>
</html>

@field_4085[]
<script src="/stat/js/field_3856.5.1.min.js"></script>
<script src="/stat/js/field_3855.src.js"></script>
<script src="field_4086.js?field_4087"></script>

<link rel="field_4088" type="text/css" href="css.css?field_4089" />
<style>body {padding: 0 field_4090} .r {field_217:right !field_3710}</style>
<h1>TestType_3857 field_3951 field_3949</h1>
$field_3868[^table::create{name	uri
TestType_3194
TestType_4091 field_2996	field_756
TestType_4091 field_2484	field_2726
}]
<div class="field_3868">
	^field_3868.menu{
		^if($form:field_3859 eq $field_3868.uri){
			<strong>$field_3868.name</strong>
		}{
			<a href="./^if(def $field_3868.uri){?field_3859=$field_3868.uri}">$field_3868.name</a>
		}
	}
</div>

$field_756[^table::create{id	name}]

^if(!def $form:field_3859){
	$field_4092[^field_4093[]]
	^field_4094[
		$.0[
			$.title[]
			$.list[$field_4092]
		]
	]
	<br />
	^field_3909[$field_4092]
}($form:field_3859 eq 'field_756'){
	^if($form:g eq 'name'){
		$g[^table::sql{select distinct field_2361, field_2371 FROM field_1785 WHERE field_2371 is not null order by field_2371}]
	}{
		$g[^table::sql{
			SELECT
				r.field_2361,
				(SELECT field_2371 FROM field_1785 WHERE field_2361 = r.field_2361 AND field_2371 is not null order by field_2136 desc limit 1) AS field_2371
			FROM
				field_1785 AS r
			WHERE
				r.field_2371 IS NOT NULL
			GROUP BY r.field_2361
			ORDER BY field_2371
		}]
	}
# Тестовый комментарий
	^rem{Тестовый комментарий: 
		1318		TestType_4095 field_4096 field_92 field_2370
		1268		TestType_1992
		1319		TestType_1978 TestType_4097
		1320		TestType_1978 TestType_4098
	}
	$g[^g.select(
		$g.field_2361 ne '1318'
		&& $g.field_2361 ne '1268'
		&& $g.field_2361 ne '1319'
		&& $g.field_2361 ne '1320'
	)]
	^if($form:field_4099 eq 'field_4100'){^field_44[$g]}

	$field_4101[^g.select($g.field_2361 == 0)]
	$g[^g.select($g.field_2361 != 0)]
	^g.sort(^g.line[])[desc]
	^g.join[$field_4101]
	^g.sort(^g.line[])[desc]

	$data[^hash::create[]]
	^g.menu{
		$data.[^data._count[]][
			$.title[$g.field_2371]
			^if(!$g.field_2361){
				$.id[0,1318,1268,1319,1320]
			}{
				$.id[$g.field_2361]
				$.name[$g.field_2371]
			}
			^if(!$g.field_2361){
				$.list[^field_4093[$g.field_2361]]
			}{
				$example[$data.0.list]
				^if($form:g eq 'name'){
					$.list[^field_4093[$g.field_2361;$g.field_2371;$example]]
				}{
					$.list[^field_4093[$g.field_2361;;$example]]
				}
			}
		]
	}
	^if(def $form:field_137){
		^field_44[$data]
	}
	^field_4094[$data]
	<br />
	<div class="field_4102">
		^data.foreach[;v]{
			<div class="field_4103">
				<div class="field_4104">$v.title</div>
				^field_3909[$v.list]
			</div>
		}
	</div>
}($form:field_3859 eq 'field_2726'){
	^field_4105[]
}

@field_4094[data][locals]
<style>
	#field_3967 {width: 1004%; height: field_4106; border: field_233 field_2604 #field_4107}
	.field_4108 {field_217:right; field_246: field_211}
	.field_4108 .field_3868 {display: field_4109; field_246: 0; field_337: field_211}
</style>
<div class="field_4108" id="field_4108">
	^if(^data._count[] > 1){
		<div id="field_4110" field_4001="type" class="field_3868 field_4111">
			<a field_4001="field_3015" class="field_4112">TestType_3644</a>
			<a field_4001="field_2841">TestType_4113 field_4038</a>
			<a field_4001="inner">TestType_4114</a>
		</div>
	}
	<div id="field_4110" field_4001="field_1815" class="field_3868 field_4111">
		<a field_4001="field_1815" class="field_4112">TestType_4115</a>
		<a field_4001="hour">TestType_4116</a>
	</div>
</div>
<div id="field_3967"></div>
# Тестовый комментарий
<script>field_4086.field_1186(^field_30:string[$data])</script>



@field_3909[field_4092][locals]
<table class="list">
	<tr>
		<th rowspan="2" class="field_4117" style="field_4118: field_4119">TestType_4120</th>
		<th colspan="2" class="field_4117" style="field_217: field_779">TestType_4113 field_4038</th>
		<th colspan="2" class="field_4117" style="field_217: field_779">TestType_4114</th>
		<th colspan="2" style="field_217: field_779">TestType_4121</th>
	</tr>
	<tr class="field_803">
		<th>field_4122</th>
		<th class="field_4117">field_3540</th>
		<th>field_4122</th>
		<th class="field_4117">field_3540</th>
		<th>field_4122</th>
        <th>field_3540</th>
	</tr>
	^field_4092.menu{
		^if($field_4092.field_4123 || $field_4092.field_4124){
			<tr^if($field_4092.field_4125){ class="title"}>
				<td class="field_4117^if($field_4092.field_4125){ r}">$field_4092.dt</td>
				<td class="r">^field_4126[$field_4092.field_4124]^if(def $field_4092.field_4127){ <span class="field_4128">field_4129: ^field_4126[$field_4092.field_4127]</span>}</td>
				<td class="r field_4117">$field_4092.field_4130^if(def $field_4092.field_4131){ <span class="field_4128">field_4129: $field_4092.field_4131</span>}</td>
				<td class="r">^field_4126[$field_4092.field_4123]^if(def $field_4092.field_4132){ <span class="field_4128">field_4129: ^field_4126[$field_4092.field_4132]</span>}</td>
				<td class="r field_4117">$field_4092.field_4133^if(def $field_4092.field_4131){ <span class="field_4128">field_4129: $field_4092.field_4134</span>}</td>
				<td class="r">^field_4126[^eval($field_4092.field_4123 + $field_4092.field_4124)]^if(def $field_4092.field_4127){ <span class="field_4128">field_4129: ^field_4126[^eval($field_4092.field_4132 + $field_4092.field_4127)]</span>}</td>
				<td class="r">^eval($field_4092.field_4133 + $field_4092.field_4130)^if(def $field_4092.field_4131){ <span class="field_4128">field_4129: ^eval($field_4092.field_4134 + $field_4092.field_4131)</span>}</td>
			</tr>
		}
	}
</table>


@field_4135[minute][locals]
$result(^math:round($minute / 60))

@field_4126[minute][locals]
$field_4136(^math:round($minute / 60))
^if(!$field_4136 && $minute){
	$field_4136($minute / 60)
	$field_4136[^field_4136.format[%.field_4137]]
}
$result[^field_4138[$field_4136]]

# Тестовый комментарий
# Тестовый комментарий
@field_4138[field_4140;field_284][field_3724;field_3727;field_3728;field_3730;field_3731;field_3732;field_3733;field_3735;field_3736;field_3737;field_3725;field_3738]
$field_284[^hash::create[$field_284]]
$field_3724[$field_4140]
$field_3730[^field_3724.split[.][field_1695]]
$field_3731[^eval(^math:abs($field_3730.0))[%.field_3081]]
$field_3732[$field_3730.1]
$field_3727(^field_284.field_3727.int(^field_3732.length[]))
$field_3725[^if(def $field_284.field_3725){$field_284.field_3725}{&field_750^;}]

^if(^field_3731.length[] > 4){
	$field_3738(^field_3731.length[] % 3)
	^if($field_3738){
		$field_3735[^field_3731.match[^^(\d{$field_3738})(\d*)]]
		$field_3733[$field_3735.1]
		$field_3731[$field_3735.2]
		$field_3728(1)
	}{
		$field_3733[]
		$field_3728(0)
	}
	$field_3733[$field_3733^field_3731.match[(\d{3})][g]{^if($field_3728){$field_3725}$match.1^field_3728.inc(1)}]
}{
	$field_3733[$field_3731]
}

$result[^if($field_4140 < 0){-}$field_3733^if($field_3727 > 0){^if(def $field_284.field_3726){$field_284.field_3726}{,}^field_3732.left($field_3727)$field_3736($field_3727-^if(def $field_3732)(^field_3732.length[])(0))^if($field_3736 > 0){$field_3737[0]^field_3737.format[%0${field_3736}d]}}]
# Тестовый комментарий




@field_4093[field_4141;field_4142;example][locals]
$list[^table::sql{
	SELECT
		TestType_4143(f.field_2139) AS year, TestType_4144(f.field_2139) AS month,
		SUM(TestType_2339(TestType_2307(TestType_2308,f.field_2139,f.field_2140) / 60)) AS minute,
		count(distinct r.id) AS field_1815
	FROM
		field_2129 AS f,
		field_1785 AS r
	WHERE
		r.uuid = f.field_2130
		AND f.field_2141 in ('field_2401','TestType_2823')
		AND r.field_2186 = 1
		AND r.field_2154 = 0
# Тестовый комментарий
		^if(def $field_4142){
			AND r.field_2371 = '$field_4142'
		}(def $field_4141){AND r.field_2361 in ($field_4141)}
	GROUP BY
		TestType_4143(f.field_2139), TestType_4144(f.field_2139)
	ORDER BY year, month
}]
# Тестовый комментарий

$field_4145[^table::sql{
	SELECT
		TestType_4143(f.field_2139) AS year, TestType_4144(f.field_2139) AS month,
		SUM(TestType_2339(TestType_2307(TestType_2308,f.field_2139,f.field_2140) / 60)) AS minute,
		count(distinct r.id) AS field_1815
	FROM
		field_2129 AS f,
		field_1785 AS r
	WHERE
		r.uuid = f.field_2130
		AND f.field_2141 in ('field_2401','TestType_2823')
		AND (r.field_2186 = 0 OR r.field_2154 = 1)
# Тестовый комментарий
		^if(def $field_4141){AND r.field_2361 in ($field_4141)}
	GROUP BY
		TestType_4143(f.field_2139), TestType_4144(f.field_2139)
	ORDER BY year, month
}]

^use[field_380.p]
$field_4092[^table::create{dt	year	month	field_4123	field_4124	field_4133	field_4130	field_4125	field_4132	field_4127	field_4134	field_4131}]


$field_4146($list.year)
^field_4145.menu{
	$dt[$field_380:field_431.month.[$field_4145.month]]
	$dt[^dt.lower[]]
	$m[^list.select($list.year == $field_4145.year && $list.month == $field_4145.month)]
	^field_4092.append{$dt	$field_4145.year	$field_4145.month	$field_4145.minute	$m.minute	$field_4145.field_1815	$m.field_1815}
	^if($field_4145.month == 12 || ^field_4145.line[] == ^field_4145.count[]){
		$year[^field_4092.select(!$field_4092.field_4125 && $field_4092.year == $field_4145.year)]
		$field_4147(0)
		$field_4148(0)
		$field_4149(0)
		$field_4150(0)
		^year.menu{
			^field_4147.inc($year.field_4123)
			^field_4148.inc($year.field_4124)
			^field_4149.inc($year.field_4133)
			^field_4150.inc($year.field_4130)
		}
		$field_4146($field_4145.year)
		^field_4092.append{$field_4145.year	.	.	$field_4147	$field_4148	$field_4149	$field_4150	1}
	}
}

^field_4092.sort(^field_4092.line[])[desc]
$now[^date::now[]]
# Тестовый комментарий
$field_4152(^now.last-day[])
# Тестовый комментарий
^if($now.day != 1){
	^if($now.day == 1){
		$field_4153[^date::create[$now]]
		^field_4153.roll[month](-1)
		$field_4154[^field_4092.select($field_4092.year eq $field_4153.year && $field_4092.month eq $field_4153.month)]
		$field_4155(^now.last-day[])
		$field_4156(^field_4153.last-day[])
		^field_4092.locate($field_4092.year eq $now.year && $field_4092.month eq $now.month)
		$field_4092.field_4132[^field_4157[$field_4154.field_4123;$field_4155;$field_4156]]
		$field_4092.field_4127[^field_4157[$field_4154.field_4124;$field_4155;$field_4156]]
		$field_4092.field_4134[^field_4157[$field_4154.field_4133;$field_4155;$field_4156]]
		$field_4092.field_4131[^field_4157[$field_4154.field_4130;$field_4155;$field_4156]]
	}{
		$field_4154[^field_4092.select($field_4092.year eq $now.year && $field_4092.month eq $now.month)]
		$field_4155($now.day)
		$field_4156(^now.last-day[])
		^field_4092.locate($field_4092.year eq $now.year && $field_4092.month eq $now.month)
		$field_4092.field_4132[^field_4158[$field_4154.field_4123;$field_4155;$field_4156]]
		$field_4092.field_4127[^field_4158[$field_4154.field_4124;$field_4155;$field_4156]]
		$field_4092.field_4134[^field_4158[$field_4154.field_4133;$field_4155;$field_4156]]
		$field_4092.field_4131[^field_4158[$field_4154.field_4130;$field_4155;$field_4156]]
	}
}

^if($example){
	$field_4159[^table::create[$field_4092]]
	$field_4092[^field_4092.select(^field_4092.line[] < 1)]
	^example.menu{
		$line[^field_4159.select($field_4159.dt eq $example.dt && $field_4159.year eq $example.year && $field_4159.month eq $example.month)]
		^if($line){
			^field_4092.join[$line]
		}{
			^field_4092.append[
				$.dt[$example.dt]
				$.year[$example.year]
				$.month[$example.month]
				$.field_4125[$example.field_4125]
			]
		}
	}
}

$result[$field_4092]

@field_4158[field_279;field_4160;field_4161][locals]
# Тестовый комментарий
# $p($field_279 / $field_4161) Тестовый комментарий
# $result($field_279 + ^math:round($p * $field_4160) Тестовый комментарий
$result(^math:round($field_279 * $field_4161 / $field_4160))

@field_4157[field_279;field_4160;field_4161]
$result(^math:round($field_279 / $field_4161 * $field_4160))














@field_4105[][locals]

^if($form:type ne 'field_1815' && $form:type ne 'hour'){
	<script>field_4086.field_4162()</script>
	^return[]
}{
	^if($form:field_4163 eq 'field_2841' || $form:field_4163 eq 'inner'){
		$field_4163[$form:field_4163]
	}{
		$field_4163[field_3015]
	}
	<script>
		field_4164['field_4165'] = '$form:type'^;
		field_4164['field_4166'] = '$field_4163'^;
	</script>
}

$field_4167[^field_4168[1]]
$field_4145[^field_4168[0]]

$all[^table::create{field_674	field_682	field_2621	field_4133	field_4130	field_4123	field_4124	field_4169	field_4170}]
^field_4167.menu{
	^if(!^field_4145.locate[field_2175;$field_4167.field_2175]){
		^field_4145.append{$field_4167.field_2175	0	0	$field_4167.field_682	$field_4167.field_2621	$field_4167.field_2003}
	}
}

^field_4145.menu{
	$field_4171[^field_4167.select($field_4167.field_2175 eq $field_4145.field_2175)]
	$field_4172[$field_4145]
	^all.append[
		$.field_674[$field_4145.field_2175]
		$.field_682[$field_4145.field_682]
		$.field_2621[$field_4145.field_2621]
		$.field_4133[$field_4171.field_1815]
		$.field_4130[$field_4172.field_1815]
		$.field_4123[$field_4171.m]
		$.field_4124[$field_4172.m]
		$.field_4169[^eval($field_4171.field_1815 + $field_4172.field_1815)]
		$.field_4170[^eval($field_4171.m + $field_4172.m)]
	]
}
^if($form:type eq 'hour'){
	^if($form:field_4163 eq 'field_2841'){
		^all.sort($all.field_4123)[desc]
	}($form:field_4163 eq 'inner'){
		^all.sort($all.field_4124)[desc]
	}{
		^all.sort($all.field_4170)[desc]
	}
}{
	^if($form:field_4163 eq 'field_2841'){
		^all.sort($all.field_4133)[desc]
	}($form:field_4163 eq 'inner'){
		^all.sort($all.field_4130)[desc]
	}{
		^all.sort($all.field_4169)[desc]
	}
}

^if($form:field_4099 eq 'field_4100'){^field_44[$.all[$all]$.field_4167[$field_4167]$.field_4145[$field_4145]]}

$limit(^form:limit.int(15))

$all[^all.select(^all.line[] <= $limit)]




<style>
	#field_3967 {width: 1004%; height: field_4106; border: field_233 field_2604 #field_4107}
	.field_4108 {field_217:right; field_246: field_211}
	.field_4108 .field_3868 {display: field_4109; field_246: 0; field_337: field_211}
</style>

<div class="field_4108" id="field_4108">
	<div id="field_4110" class="field_3868">
		^if($form:field_4163 eq 'field_2841'){
			<a href="?field_3859=$form:field_3859&type=$form:type^if(def $form:limit){&limit=$form:limit}">TestType_3644</a>
			<a class="field_4112">TestType_4113 field_4038</a>
			<a href="?field_3859=$form:field_3859&field_4163=inner&type=$form:type^if(def $form:limit){&limit=$form:limit}">TestType_4114</a>
		}($form:field_4163 eq 'inner'){
			<a href="?field_3859=$form:field_3859&type=$form:type^if(def $form:limit){&limit=$form:limit}">TestType_3644</a>
			<a href="?field_3859=$form:field_3859&field_4163=field_2841&type=$form:type^if(def $form:limit){&limit=$form:limit}">TestType_4113 field_4038</a>
			<a class="field_4112">TestType_4114</a>
		}{
			<a class="field_4112">TestType_3644</a>
			<a href="?field_3859=$form:field_3859&field_4163=field_2841&type=$form:type^if(def $form:limit){&limit=$form:limit}">TestType_4113 field_4038</a>
			<a href="?field_3859=$form:field_3859&field_4163=inner&type=$form:type^if(def $form:limit){&limit=$form:limit}">TestType_4114</a>
		}
	</div>
	<div id="field_4110" class="field_3868">
		^if($form:type eq 'field_1815'){
			<a class="field_4112">TestType_4115</a>
			<a href="?field_3859=$form:field_3859^if(def $form:field_4163){&field_4163=$form:field_4163}&type=hour^if(def $form:limit){&limit=$form:limit}">TestType_4116</a>
		}{
			<a href="?field_3859=$form:field_3859^if(def $form:field_4163){&field_4163=$form:field_4163}&type=field_1815^if(def $form:limit){&limit=$form:limit}">TestType_4115</a>
            <a class="field_4112">TestType_4116</a>
		}
	</div>
</div>
<div id="field_3967"></div>
<br />

<table class="list">
	<tr>
		<th rowspan="2" class="field_4117" style="field_4118:field_4119">TestType_2981</th>
		<th colspan="2" class="field_4117" style="field_217: field_779">TestType_4113 field_4038</th>
		<th colspan="2" class="field_4117" style="field_217: field_779">TestType_4114</th>
		<th colspan="2" style="field_217: field_779">TestType_4121</th>
	</tr>
	<tr class="field_803">
		<th>field_4122</th>
		<th class="field_4117">field_3540</th>
		<th>field_4122</th>
		<th class="field_4117">field_3540</th>
		<th>field_4122</th>
        <th>field_3540</th>
	</tr>
	^all.menu{
		<tr>
			<td class="field_4117"><a href="https://field_2726.field_1859.field_1205/$all.field_674">$all.field_682 $all.field_2621</a></td>
			<td class="r field_4117">^field_4126[$all.field_4123]</td>
			<td class="r">^all.field_4133.int(0)</td>
			<td class="r field_4117">^field_4126[$all.field_4124]</td>
			<td class="r">^all.field_4130.int(0)</td>
			<td class="r">^field_4126[$all.field_4170]</td>
			<td class="r">^all.field_4169.int(0)</td>
# Тестовый комментарий
		</tr>
	}
</table>
<div style="field_4006: field_4173"><em>* field_3540 field_4174 field_1360 field_4175 30 field_4176</em></div>

$field_3964[
	$.list[^hash::create[]]
]
^all.menu{
	$l(^all.line[])
	$field_4177[^all.select(^all.line[] == $l)]
	$field_3964.list.[^field_3964.list._count[]][
		$.name[$field_4177.field_682 $field_4177.field_2621]
		$.field_4178[^field_4177.field_4133.int(0)]
		$.field_4179[^field_4177.field_4130.int(0)]
		$.field_4180[$field_4177.field_4169]
		$.field_4181[^field_4135[$field_4177.field_4123]]
		$.field_4182[^field_4135[$field_4177.field_4124]]
		$.field_4183[^field_4135[$field_4177.field_4170]]
	]
}
<script>field_4086.field_4184(^field_30:string[$field_3964])</script>



@field_4168[field_2158][locals]
$result[^table::sql{
	SELECT
		m.field_2175, count(DISTINCT m.field_2159) AS field_1815, SUM(r.field_690) AS m,
		p.field_682, p.field_2621, p.field_2003
	FROM
		field_2182 AS m,
		field_1785 AS r,
		field_1975.field_1805 AS p
	WHERE
		m.field_2175 is not null
		AND r.id = m.field_2159
		AND r.field_2136 >= field_2157(now(), field_2151 30 day)
		AND p.field_674 = m.field_2175
		^if($field_2158){
			AND r.field_2186 = 1
        	AND r.field_2154 = 0
		}{
			AND (r.field_2186 = 0 OR r.field_2154 = 1)
		}
	GROUP BY m.field_2175
	^if($form:type eq 'hour'){
		ORDER BY m desc
	}{
		ORDER BY TestType_4185 desc
	}
	LIMIT 1003
}]
