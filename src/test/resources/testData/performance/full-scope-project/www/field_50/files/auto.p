@field_238[]
$result[^hash::create[]]
$list[^table::sql{
	SELECT
		f.id, r.field_2135 AS name, r.field_2136, f.field_2130, f.field_2143, f.field_2141, f.field_2130, f.field_2147, f.field_2343,
		r.id AS field_2551, r.field_2132, r.field_2156
	FROM
		field_2129 AS f,
		field_1785 AS r
	WHERE
		^if(def $form:uid){
			r.field_2132 = '$form:uid'
		}{
			f.field_2139 >= field_2157(now(), field_2151 1 month)
		}
		AND (
			f.field_2141 in ('TestType_2823')
			OR (
				r.field_2156 = 'field_2579'
				AND f.field_2141 IN ('TestType_2824','TestType_2825','TestType_2826','TestType_2827','TestType_2828','TestType_2829','TestType_2830','TestType_2831','TestType_2832')
			)
		)
		AND f.field_2130 = r.uuid
		AND r.id not in (SELECT field_2159 FROM field_2182 WHERE field_2175 = 'field_2374')
		AND r.field_2320 = 0
	ORDER BY field_2147 desc
}]

^if(!$list){
	$result[
		$.field_687(true)
		$.field_2833[^if(def $form:uid){field_694;field_694 list} not field_2834]
	]
	^return[$result]
}

$field_2835[^table::sql{
	SELECT
		m.field_2159, m.field_2175, m.field_2176, m.field_2190, m.field_2205, m.field_2201, m.field_2195, m.field_2180, m.field_2165,
		CONCAT(p.field_682, ' ', p.field_2621) AS field_2836
	FROM
		field_2182 AS m
		LEFT JOIN field_1975.field_1805 AS p on p.field_674 = m.field_2175
	WHERE
		m.field_2159 in (^list.menu{$list.field_2551}[,])
}]



^list.menu{
	$type[field_1797]
	^if(def $list.field_2143){
		$type[field_1971]
	}($list.field_2156 eq 'field_2579'){
		$type[field_2579]
	}

	$field_2837[^field_2835.select($field_2835.field_2159 == $list.field_2551)]
	$field_2838[^field_2837.select($field_2837.field_2205 > 0)]
	$field_1899[^hash::create[]]
	^field_2838.menu{
		^if($field_2838.field_2205){
			$field_1899.[$field_2838.field_2205][$field_2838.field_2205]
		}
		^if(def $field_2838.field_2201){
			$field_2839[^json:parse[^taint[as-is][$field_2838.field_2201]]]
			^field_2839.foreach[field_698;]{
				$field_1899.[$field_698][$field_698]
			}
		}
	}
	$users[
		$.field_2840[^hash::create[]]
		$.field_2841[^hash::create[]]
	]
	$field_2842[^hash::create[]]
	^field_2837.menu{
		^if(def $field_2837.field_2175){
			^continue(^field_2842.contains[$field_2837.field_2175])
			$field_2842.[$field_2837.field_2175][]
			$field_2843[
				$.field_674[$field_2837.field_2175]
				$.name[$field_2837.field_2836]
				$.field_24[https://field_2726.field_1859.field_1205/$field_2837.field_2175]
				^if($field_2837.field_2176){
					$.field_192(true)
				}
			]
			$users.field_2840.[^users.field_2840._count[]][$field_2843]
		}{
			$field_2843[
				$.name[$field_2837.field_2195]
			]
			^if(!def $field_2843.name){
				$field_2843.name[$field_2837.field_2180]
			}
			$field_2843.field_1874[$field_2837.field_2165]
			^if($field_2837.field_2190){
				$field_2843.field_24[https://field_848.field_1859.field_1205/field_1805/$field_2837.field_2190/]
			}
			$users.field_2841.[^users.field_2841._count[]][$field_2843]
		}
	}

	$field_2844[
		$.id[$list.id]
		$.name[$list.name]
		$.dt[$list.field_2136]
		$.field_24[https://reports.field_1859.field_1205/item/$list.field_2132]
		$.type[$type]
		$.field_698($field_2838.field_2205)
		$.field_1899[$field_1899]
		$.field_2845[^field_2379[${list.id}.$list.field_2141]]
		$.field_1605[https://reports.field_1859.field_1205/field_50/files/?download=$list.id&type=field_1605]
		$.field_2147[$list.field_2147]
		$.field_2130[$list.field_2130]
		$.field_2343[$list.field_2343]
# $.version(1) Тестовый комментарий
	]
	^if($type eq 'field_1797'){
		$field_2846[^math:md5[$list.field_2130]]
        $field_2844.field_2688[/files/json/field_2360/^field_2846.left(1)/${field_2846}.json.p]
        $field_2844.field_2360[https://reports.field_1859.field_1205/field_50/files/?download=$list.id&type=field_2360]
	}($type eq 'field_1971'){
		$field_2847[^table::sql{select field_2343 from field_2129 WHERE field_2130 = '$list.field_2130' AND field_2141 = 'TestType_2830' AND field_2343 is not null}]
		^if($field_2847){
			$field_2376[/files/json/field_2360/^field_2847.field_2343.left(1)/${field_2847.field_2343}.json.p]
			^if(-f $field_2376){
				$field_2844.field_2848[$field_2376]
				$field_2844.field_2849[https://reports.field_1859.field_1205/field_50/files/?download=$list.id&type=field_2850]
			}
		}
	}
	$field_2844.users[$users]
	$result.[^result._count[]][$field_2844]
}
$field_2851(def $form:uid)
^if($field_2851){
	^field_2852[$result]
}

^if(def $form:download){
	$field_2844[^result.select[;v]($v.id eq $form:download)]
	^result.foreach[;v]{
		^if($v.id eq $form:download){
			$field_2844[$v]
			^break[]
		}
	}
	$type[field_1605]
	$src[$field_2844.field_2845]
	^if($form:type eq 'field_2360'){
		$type[field_2360]
		$src[$field_2844.field_2688]
	}($form:type eq 'field_2850'){
		$type[field_2850]
		$src[$field_2844.field_2848]
	}
	^if(!-f $src){
		$response:status(1275)
		$result[]
		^return[$result]
	}

	^if($type eq 'field_1605'){
		$response:body[
			$.file[$src]
			$.name[^file:basename[$src]]
		]
	}{
		$f[^file::load[text;$src]]
		$response:content-type[application/json]
		$response:body[^taint[as-is][$f.text]]
	}

	$result[]
}{
	^if(!def $form:field_2853){
		^result.foreach[;v]{
			^v.delete[field_2688]
			^v.delete[field_2845]
			^v.delete[field_2147]
			^v.delete[field_2343]
			^v.delete[field_2848]
			^v.delete[field_2130]
		}
	}
}

^if(def $form:uid){
	$result[^result.at[first]]
}

@field_2852[list][locals]
^list.foreach[k;v]{
	^if(def $v.field_2688 && -f $v.field_2688){
		$f[^file::load[text;$v.field_2688]]
		$v.field_2360[^file::load[text;$v.field_2688]]
		$v.field_2360[^json:parse[^taint[as-is][$v.field_2360.text]]]
	}
	^if(def $v.field_2848 && -f $v.field_2848){
		$v.field_2849[^file::load[text;$v.field_2848]]
		$v.field_2849[^json:parse[^taint[as-is][$v.field_2849.text]]]
	}

	$field_2846[^math:md5[$v.field_2130]]
	$field_2377[/files/json/field_2532/^field_2846.left(1)/${field_2846}.json.p]
	^if(!-f $field_2377 && def $v.field_2343){
		$field_2377[/files/json/field_2532/^v.field_2343.left(1)/${v.field_2343}.json.p]
	}
	^if(-f $field_2377){
		$field_2532[^file::load[text;$field_2377]]
		$field_2532[^json:parse[^taint[as-is][$field_2532.text]]]
		^if(def $field_2532.field_2854){
			$v.field_2855[$field_2532.field_2854]
		}
	}

	$field_2856[^math:md5[$v.id]]
	$sourcePath[/files/json/field_2556/^field_2856.left(1)/${field_2856}.json]

	^if(-f $sourcePath){
		$v.field_2571[^file::load[text;$sourcePath]]
		$v.field_2571[^json:parse[^taint[as-is][$v.field_2571.text]]]
	}
}
